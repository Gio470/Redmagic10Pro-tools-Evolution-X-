package com.elitedarkkaiser.redmagic

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock

class AutoFanService : Service() {

    companion object {
        private const val HOT_POLL_MS = 15000L
        private const val COOL_POLL_MS = 60000L
        private const val HOT_TEMP_THRESHOLD_F = 95f
        private const val HYSTERESIS_F = 5f

        /** Whether it is up, for whoever would start it only if it is not. */
        @Volatile var running = false
            private set

        /** Something else has set the fan: the level last set here no longer says what it is at. */
        @Volatile var fanMoved = false

        /** Told each time this has changed the fan's level. */
        @Volatile var onLevelSet: (() -> Unit)? = null

        private const val ACTION_LOOK = "com.elitedarkkaiser.redmagic.AUTO_FAN_LOOK"
    }

    private val handler = Handler(Looper.getMainLooper())
    private var refused = false
    private var lastAppliedLevel = -1

    private val loop = object : Runnable {
        override fun run() {
            val tempF = HardwareController.readTemperatureF()
            AppNotice.fanTemperature(this@AutoFanService, tempF?.let { (it - 32f) * 5f / 9f })
            if (fanMoved) {
                fanMoved = false
                lastAppliedLevel = -1
            }
            // The call has it stopped, and has this look again once it is over.
            if (CallLightingState.fanPaused(this@AutoFanService)) {
                lastAppliedLevel = 0
                lookAgainIn(COOL_POLL_MS)
                return
            }
            // A game's own level is not to be lowered by this, only raised, and off stays off.
            val held = GameModeService.heldFanLevel
            val nextLevel = chooseStableFanLevel(tempF, lastAppliedLevel)
                ?.let { if (held < 0) 0 else maxOf(it, held) }

            if (!HardwareScreenPolicy.isScreenInteractive(this@AutoFanService)) {
                if (HardwareScreenPolicy.coolingShouldStopWhileScreenOff(tempF)) {
                    // The level too: left as it was, the fan reads as switched off by hand.
                    HardwareController.setFanLevel(0)
                    lastAppliedLevel = 0
                    lookAgainIn(COOL_POLL_MS)
                    return
                }
            }

            if (nextLevel != null && (nextLevel != lastAppliedLevel || com.elitedarkkaiser.redmagic.parts.CoolingOverrides.floor > 0)) {
                if (HardwareScreenPolicy.blockCoolingWhileScreenOffUnlessHot(this@AutoFanService, "auto-fan-screen-off")) {
                    // Which has switched the fan off, so it has to be set again to run.
                    lastAppliedLevel = 0
                    lookAgainIn(COOL_POLL_MS)
                    return
                }
                HardwareController.setFanLevel(nextLevel)
                val changed = nextLevel != lastAppliedLevel
                lastAppliedLevel = nextLevel
                if (changed) runCatching { onLevelSet?.invoke() }
            }

            val nextDelay = if ((tempF ?: 0f) >= HOT_TEMP_THRESHOLD_F) HOT_POLL_MS else COOL_POLL_MS
            lookAgainIn(nextDelay)
        }
    }

    /** The screen going off or on changes what the fan should do, at once and not at the next look. */
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent?) = lookNow()
    }

    /** For while the phone sleeps, when [handler]'s delays stand still and the fan would run on. */
    private val wake by lazy {
        PendingIntent.getService(
            this, 0, Intent(this, AutoFanService::class.java).setAction(ACTION_LOOK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private fun lookNow() {
        handler.removeCallbacks(loop)
        loop.run()
    }

    private fun lookAgainIn(delay: Long) {
        handler.removeCallbacks(loop)
        handler.postDelayed(loop, delay)
        val alarms = getSystemService(AlarmManager::class.java)
        if (lastAppliedLevel > 0 && !HardwareScreenPolicy.isScreenInteractive(this)) {
            alarms.setAndAllowWhileIdle(
                AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + COOL_POLL_MS, wake
            )
        } else {
            alarms.cancel(wake)
        }
    }

    override fun onCreate() {
        super.onCreate()
        running = true
        if (!AppNotice.hold(this)) {
            refused = true
            return
        }
        // The level is written whatever it reads now: a fan that was switched off keeps the level it
        // had, and taken at its word it would never be switched on again.
        lastAppliedLevel = -1
        registerReceiver(screenReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        })
        handler.post(loop)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (refused) return START_NOT_STICKY
        if (intent?.action == ACTION_LOOK) {
            lookNow()
        } else {
            // Chosen again, perhaps after the fan was changed by hand.
            fanMoved = true
            handler.removeCallbacks(loop)
            handler.post(loop)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        handler.removeCallbacks(loop)
        runCatching { unregisterReceiver(screenReceiver) }
        getSystemService(AlarmManager::class.java).cancel(wake)
        AppNotice.fanTemperature(this, null)
        AppNotice.released(this)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun chooseStableFanLevel(tempF: Float?, currentLevel: Int): Int? {
        if (tempF == null) return currentLevel.takeIf { it >= 0 }

        val baseLevel = HardwareController.chooseAutoFanLevelForTempF(tempF)

        if (currentLevel < 0) return baseLevel

        if (baseLevel > currentLevel) {
            return baseLevel
        }

        if (baseLevel < currentLevel) {
            val holdThreshold = when (currentLevel) {
                5 -> 131f - HYSTERESIS_F
                4 -> 122f - HYSTERESIS_F
                3 -> 113f - HYSTERESIS_F
                2 -> 104f - HYSTERESIS_F
                1 -> 95f - HYSTERESIS_F
                else -> Float.MIN_VALUE
            }

            return if (tempF < holdThreshold) baseLevel else currentLevel
        }

        return currentLevel
    }
}
