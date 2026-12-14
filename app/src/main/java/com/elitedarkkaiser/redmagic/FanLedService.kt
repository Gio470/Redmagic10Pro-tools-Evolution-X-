package com.elitedarkkaiser.redmagic

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper

class FanLedService : Service() {

    companion object {
        private const val CHANNEL_ID = "fan_led_service_channel"
        private const val NOTIF_ID = 1102

        /** Whether it is up, for whoever would start it only to have it write everything again. */
        @Volatile var running = false
            private set
    }

    private val handler = Handler(Looper.getMainLooper())
    private var cycleRunnable: Runnable? = null

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    if (ChargingLedState.isEnabled(this@FanLedService) &&
                        ChargingLedState.isChargingNow(this@FanLedService)
                    ) {
                        ChargingLedState.setActive(this@FanLedService, true)
                        ChargingLedState.applyChargingProfile(this@FanLedService)
                    } else {
                        turnOffAllManagedLeds()
                    }
                }
                Intent.ACTION_SCREEN_ON,
                Intent.ACTION_USER_PRESENT -> {
                    handler.postDelayed({
                        reapplySavedLedState()
                    }, 1500)
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        running = true
        ChargingLedRecovery.repairStaleChargingOwnership(this)
        createNotificationChannel()
        startForeground(NOTIF_ID, buildNotification("Keeping your LED settings applied"))
        registerFanLedReceiver()
        reapplySavedLedState()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        reapplySavedLedState()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running = false
        try {
            unregisterReceiver(screenReceiver)
        } catch (_: Throwable) {
        }
        stopColorCycle()
        handler.removeCallbacksAndMessages(null)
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
                    Thread {
                        if (cycleSelected() && mayCycleNow()) HardwareController.setFanLedEffect(effectName, color, keepLit = true)
                    }.start()
                } else if (!waiting) {
                    waiting = true
                    HardwareController.remark("colour cycle waiting: ${lightsHeldBy()}")
                }
                handler.postDelayed(this, periodMs)
            }
        }.also { handler.post(it) }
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
        val prefs = getSharedPreferences("redmagic_hw_controls_prefs", Context.MODE_PRIVATE)

        val fanEnabled = prefs.getBoolean("fan_led_enabled", false)
        val fanEffect = prefs.getString("fan_led_effect", "steady") ?: "steady"
        val fanColor = prefs.getInt("fan_led_color", 5)

        // Ahead of the check below: the rotation looks for itself, each step, at who has the
        // lights, so it is set going whoever that is right now.
        stopColorCycle()
        val cycling = fanEnabled && fanColor == FanLedCycle.CYCLE_COLOR
        if (cycling) startColorCycle(fanEffect)

        if (!LedOwnership.canNormalApply(this)) {
            android.util.Log.i(
                "RedmagicLedOwnership",
                "FanLedService skipped normal LED apply because owner=${LedOwnership.current(this)}"
            )
            HardwareController.remark("normal lights not applied: ${lightsHeldBy()}")
            return
        }

        val logoEnabled = prefs.getBoolean("logo_led_enabled", false)
        val logoEffect = prefs.getString("logo_led_effect", "steady") ?: "steady"
        val logoColor = prefs.getInt("logo_led_color", 1)

        val shoulderEnabled = prefs.getBoolean("shoulder_led_enabled", false)
        val shoulderEffect = prefs.getString("shoulder_led_effect", "breathe") ?: "breathe"
        val shoulderColor = prefs.getInt("shoulder_led_color", 8)

        if (fanEnabled) {
            when {
                cycling -> Unit
                // No setFanLedEnabled(true) first: there is no enable for this zone, so that call
                // is a plain green write, and the preset that follows has to undo it.
                fanEffect.startsWith("preset:") ->
                    HardwareController.setFanLedStockPreset(fanEffect.removePrefix("preset:"))
                else -> HardwareController.setFanLedEffect(fanEffect, fanColor)
            }
        } else {
            HardwareController.setFanLedEnabled(false)
        }

        if (logoEnabled) {
            HardwareController.setLogoLedEffect(logoEffect, logoColor)
        } else {
            HardwareController.setLogoLedEnabled(false)
        }

        if (shoulderEnabled) {
            HardwareController.setShoulderLedEffect(shoulderEffect, shoulderColor)
        } else {
            HardwareController.setShoulderLedEnabled(false)
        }

        if (fanEnabled || logoEnabled || shoulderEnabled) {
            updateNotification(
                "Fan: " +
                    (if (fanEnabled) "on" else "off") +
                    " · Logo: " +
                    (if (logoEnabled) "on" else "off") +
                    " · Triggers: " +
                    (if (shoulderEnabled) "on" else "off")
            )
        } else {
            stopSelf()
        }
    }

    private fun turnOffAllManagedLeds() {
        // Or the rotation keeps writing colours over the off state, with the screen off.
        stopColorCycle()
        HardwareController.setFanLedEnabled(false)
        HardwareController.setLogoLedEnabled(false)
        HardwareController.setShoulderLedEnabled(false)
    }

    private fun buildNotification(text: String): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            Notification.Builder(this)
        }

        return builder
            .setContentTitle("Redmagic Tools")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIF_ID, buildNotification(text))
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "LED Persistence Service",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps your LED settings applied"
            }

            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }
}

