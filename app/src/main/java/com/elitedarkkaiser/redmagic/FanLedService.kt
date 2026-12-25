package com.elitedarkkaiser.redmagic

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.IBinder
import android.os.Looper

class FanLedService : Service() {

    companion object {
        /** Whether it is up, for whoever would start it only to have it write everything again. */
        @Volatile var running = false
            private set
    }

    private val handler = Handler(Looper.getMainLooper())
    private var cycleRunnable: Runnable? = null
    private val reapply = Runnable { reapplySavedLedState() }
    private val steps = java.util.concurrent.Executors.newSingleThreadExecutor()
    private var refused = false

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    handler.removeCallbacks(reapply)
                    if (ChargingLedState.isEnabled(this@FanLedService) &&
                        ChargingLedState.isChargingNow(this@FanLedService)
                    ) {
                        ChargingLedState.setActive(this@FanLedService, true)
                        ChargingLedState.applyChargingProfile(this@FanLedService)
                    } else if (LedOwnership.current(this@FanLedService) == LedOwner.CALL) {
                        // A call keeps its lights on with the screen off.
                        stopColorCycle()
                    } else {
                        turnOffAllManagedLeds()
                    }
                }
                Intent.ACTION_SCREEN_ON,
                Intent.ACTION_USER_PRESENT -> {
                    handler.removeCallbacks(reapply)
                    handler.postDelayed(reapply, 1500)
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        running = true
        // Refused where the system brings this back by itself while the app is out of sight.
        refused = !AppNotice.hold(this)
        if (refused) return
        ChargingLedRecovery.repairStaleChargingOwnership(this)
        registerFanLedReceiver()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (refused) return START_NOT_STICKY
        reapplySavedLedState()
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        try {
            unregisterReceiver(screenReceiver)
        } catch (_: Throwable) {
        }
        stopColorCycle()
        handler.removeCallbacksAndMessages(null)
        steps.shutdown()
        AppNotice.released(this)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /**
     * Walks the chosen colours under [effect], one write per step, for as long as the rotation is
     * what's selected. Each write is a root shell, so the step is floored in [FanLedCycle].
     *
     * Off the main thread: the write blocks on that shell, and this is the only loop in the app
     * that makes one on a timer.
     */
    private fun startColorCycle(effect: String) {
        val colors = FanLedCycle.colors(this)
        val periodMs = FanLedCycle.speedMs(this).toLong()
        val effectName = if (effect.startsWith("preset:")) "flow" else effect
        var index = 0
        var waiting = false

        cycleRunnable = object : Runnable {
            override fun run() {
                // Checked every step rather than only at the start: the rotation outlives whatever
                // set it going, so it has to notice the LED being switched off or the selection
                // moving to a single colour, neither of which comes back through here. The screen
                // going off ends it too; coming on again, it re-applies everything.
                if (!cycleSelected() || !HardwareScreenPolicy.isScreenInteractive(this@FanLedService)) {
                    stopColorCycle()
                    return
                }
                // A game, a call, charging or an open profile page only borrows the lights, and
                // handing them back does not come through here either. So the rotation keeps time
                // while they are away and carries on by itself: ending it here ended it for good.
                if (mayCycleNow()) {
                    waiting = false
                    val color = colors[index % colors.size]
                    index++
                    steps.execute { step(effectName, color) }
                } else if (!waiting) {
                    waiting = true
                    HardwareController.remark("colour cycle waiting: ${lightsHeldBy()}")
                }
                handler.postDelayed(this, periodMs)
            }
        }.also { handler.post(it) }
    }

    private fun step(effect: String, color: Int) {
        fun lit() = HardwareScreenPolicy.isScreenInteractive(this)
        if (!lit() || !cycleSelected() || !mayCycleNow()) return
        HardwareController.setFanLedEffect(effect, color)
        // The screen went off while that was being written, which may have been after the light was.
        if (!lit() && LedOwnership.current(this) == LedOwner.NORMAL) HardwareController.turnFanLedOff()
    }

    private fun cycleSelected(): Boolean {
        val fan = savedFanLedStateStorage(this)
        return fan.enabled && fan.color == FanLedCycle.CYCLE_COLOR
    }

    /**
     * The Fan LED page shows what is being picked whoever has the lights: a single colour by
     * writing it straight out, and the rotation by this.
     */
    private fun mayCycleNow(): Boolean = FanLedCycle.picking || LedOwnership.canNormalApply(this)

    private fun lightsHeldBy(): String =
        if (LedPreview.isActive) "a profile page is previewing"
        else "lights held by ${LedOwnership.current(this)}"

    private fun stopColorCycle() {
        cycleRunnable?.let { handler.removeCallbacks(it) }
        cycleRunnable = null
    }

    private fun registerFanLedReceiver() {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        registerReceiver(screenReceiver, filter)
    }

    private fun reapplySavedLedState() {
        // The screen coming on brings this back. Until then nothing of it is to shine, and what a
        // call has left on goes off; lights that are charging's or a call's are not touched.
        if (!HardwareScreenPolicy.isScreenInteractive(this)) {
            val charging = ChargingLedState.isEnabled(this) && ChargingLedState.isChargingNow(this)
            if (!charging && LedOwnership.current(this) == LedOwner.NORMAL) turnOffAllManagedLeds()
            return
        }
        val fan = savedFanLedStateStorage(this)

        // Ahead of the check below: the rotation looks for itself, each step, at who has the
        // lights, so it is set going whoever that is right now.
        stopColorCycle()
        if (fan.enabled && fan.color == FanLedCycle.CYCLE_COLOR) startColorCycle(fan.effect)

        if (!LedOwnership.canNormalApply(this)) {
            android.util.Log.i(
                "RedmagicLedOwnership",
                "FanLedService skipped normal LED apply because owner=${LedOwnership.current(this)}"
            )
            HardwareController.remark("normal lights not applied: ${lightsHeldBy()}")
            return
        }

        NormalLights.write(this)
        if (!NormalLights.wanted(this)) AppNotice.end(this)
    }

    private fun turnOffAllManagedLeds() {
        // Or the rotation keeps writing colours over the off state, with the screen off.
        stopColorCycle()
        HardwareController.turnFanLedOff()
        HardwareController.turnLogoLedOff()
        HardwareController.turnShoulderLedOff()
    }
}
