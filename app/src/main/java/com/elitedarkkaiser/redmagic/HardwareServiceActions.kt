package com.elitedarkkaiser.redmagic

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

object HardwareServiceActions {
    fun startAutoFan(context: Context) {
        startForegroundCapableService(context, Intent(context, AutoFanService::class.java))
    }

    fun stopAutoFan(context: Context) {
        context.stopService(Intent(context, AutoFanService::class.java))
    }

    fun startFanLed(context: Context) {
        startForegroundCapableService(context, Intent(context, FanLedService::class.java))
    }

    fun stopFanLed(context: Context) {
        context.stopService(Intent(context, FanLedService::class.java))
    }

    /**
     * Brings the LED service back where a light is switched on and it is not up. Nothing else
     * does after a restart, an update of the app, or the system ending the app, and with the
     * service go the colour rotation and the switching off with the screen.
     *
     * Does nothing while it is running, so it is safe to call wherever that might have happened.
     * Never throws: called from out of sight, the system may refuse the start.
     */
    fun ensureFanLed(context: Context) {
        if (FanLedService.running) return
        val wanted = savedFanLedStateStorage(context).enabled ||
            savedLogoLedStateStorage(context).enabled ||
            savedShoulderLedStateStorage(context).enabled
        if (!wanted) return
        runCatching { startFanLed(context) }
            .onFailure { android.util.Log.w("RedmagicLed", "The LED service could not be started", it) }
    }

    fun startTriggers(context: Context) {
        context.startService(Intent(context, TriggerRootService::class.java))
    }

    fun stopTriggers(context: Context) {
        context.stopService(Intent(context, TriggerRootService::class.java))
        HardwareController.disableTriggers()
    }

    fun startChargingMode(context: Context) {
        context.startService(Intent(context, ChargingModeService::class.java))
    }

    fun startCallLighting(context: Context) {
        context.startService(Intent(context, CallLightingService::class.java))
    }

    fun stopCallLighting(context: Context) {
        context.stopService(Intent(context, CallLightingService::class.java))
    }

    fun enqueueFanLedRestore(context: Context, delaySeconds: Long = 2) {
        val request = OneTimeWorkRequestBuilder<FanLedRestoreWorker>()
            .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
            .addTag("fan_led_manual_restore")
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            "fan_led_manual_restore",
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    private fun startForegroundCapableService(context: Context, intent: Intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent)
        } else {
            context.startService(intent)
        }
    }
}

