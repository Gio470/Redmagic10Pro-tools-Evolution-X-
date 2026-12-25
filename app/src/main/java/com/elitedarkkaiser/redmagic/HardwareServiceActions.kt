package com.elitedarkkaiser.redmagic

import android.app.Service
import android.content.Context
import android.content.Intent
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.elitedarkkaiser.redmagic.gametrigger.GameTrigger
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

object HardwareServiceActions {
    private val writer = Executors.newSingleThreadExecutor { task ->
        Thread(task, "hardware-writes").apply { isDaemon = true }
    }

    /** Writes to the phone, one after another in the order asked for and off the main thread. */
    fun write(work: () -> Unit) = writer.execute {
        runCatching(work).onFailure { android.util.Log.w("RedmagicHardware", "A write failed", it) }
    }

    /** Throws if Android refuses it, which it may do while the app is out of sight. */
    fun startAutoFan(context: Context) {
        start(context, AutoFanService::class.java, AutoFanService.running)
    }

    /** Has automatic fan control set its own level again, after something else had the fan. */
    fun resumeAutoFan(context: Context) {
        AutoFanService.fanMoved = true
        if (!AutoFanService.running) return ensureAutoFan(context)
        runCatching { startAutoFan(context) }
    }

    /**
     * Brings Auto fan back where it is switched on and not up, which is how a restart or an update
     * of the app leaves it: shown as on, with nothing watching the temperature.
     *
     * Never throws: called from out of sight, the system may refuse the start.
     */
    fun ensureAutoFan(context: Context) {
        if (AutoFanService.running || !isAutoFanEnabledStorage(context)) return
        // A call that pauses the fan starts it again itself.
        if (CallLightingState.fanPaused(context)) return
        runCatching { startAutoFan(context) }
            .onFailure { android.util.Log.w("RedmagicFan", "Auto fan could not be started", it) }
    }

    /**
     * Sets a fan that was left running at a level of its own running again after a restart, which
     * the app and the quick controls show it as. Not on the main thread.
     */
    fun restoreFanAfterRestart(context: Context) {
        if (!isFanPowerEnabledStorage(context) || isAutoFanEnabledStorage(context)) return
        if ((QuickControls.observedFanLevel(context) ?: 0) == 0) return
        val level = lastFanLevelStorage(context)
        if (HardwareController.setFanLevel(level)) QuickControls.onFanObserved(context, level)
    }

    fun stopAutoFan(context: Context) {
        AppNotice.stop(context, AutoFanService::class.java)
    }

    /** False if Android refused it. */
    fun startFanLed(context: Context): Boolean = tryStart(context, FanLedService::class.java, FanLedService.running)

    fun stopFanLed(context: Context) {
        AppNotice.stop(context, FanLedService::class.java)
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
        if (NormalLights.wanted(context)) startFanLed(context)
    }

    /** The normal lights again, or none, once a call or charging has let go of them. */
    fun restoreNormalLights(context: Context) {
        val app = context.applicationContext
        val lit = NormalLights.wanted(app)
        if (lit && startFanLed(app)) return
        // Nothing for the service to keep, or it may not start from here.
        write {
            if (!LedOwnership.canNormalApply(app)) return@write
            if (lit && HardwareScreenPolicy.isScreenInteractive(app)) NormalLights.write(app)
            else HardwareController.turnOffAllLeds()
        }
    }

    /**
     * Whether the triggers are switched on, also where the system or an update of the app has ended
     * them. A restart of the phone switches them off, unless they are to start with it.
     */
    fun triggersWanted(context: Context): Boolean = TriggerRootService.active ||
        RuntimeState.prefs(context).getInt(RuntimeState.TRIGGERS_ON_BOOT, -1) == PerfTweaks.bootCount(context)

    fun startTriggers(context: Context) {
        RuntimeState.prefs(context).edit().putInt(RuntimeState.TRIGGERS_ON_BOOT, PerfTweaks.bootCount(context)).apply()
        TriggerRootService.active = true
        if (!tryStart(context, TriggerRootService::class.java, TriggerRootService.running)) TriggerRootService.active = false
    }

    fun stopTriggers(context: Context) {
        RuntimeState.prefs(context).edit().remove(RuntimeState.TRIGGERS_ON_BOOT).apply()
        TriggerRootService.active = false
        AppNotice.stop(context, TriggerRootService::class.java)
        // The stock system goes on using the sensors, and so does a mapped game.
        if (HardwareController.onRedMagicOs) return
        write { if (!TriggerRootService.active && !GameTrigger.ownsTriggers()) HardwareController.disableTriggers() }
    }

    /** Also what has the service, or charging's lights, stop once the switch is off. */
    fun startChargingMode(context: Context) {
        if (!ChargingModeService.running && !ChargingLedState.isEnabled(context) && !ChargingLedState.isActive(context)) return
        tryStart(context, ChargingModeService::class.java, ChargingModeService.running)
    }

    /** False if Android refused it. */
    fun startCallLighting(context: Context): Boolean =
        tryStart(context, CallLightingService::class.java, CallLightingService.running)

    /** Switches call lighting off, giving back the lights and the fan if a call has them. */
    fun endCallLighting(context: Context) {
        if (CallLightingState.isActive(context)) startCallLighting(context) else stopCallLighting(context)
    }

    /**
     * Brings back what waits in the background, where it is switched on and the system or an update
     * of the app has ended it. Safe to call at any time.
     */
    fun ensureBackground(context: Context) {
        if (!ChargingModeService.running) startChargingMode(context)
        if (!TriggerRootService.running && triggersWanted(context)) startTriggers(context)
        // Up without its notice, Android would end it a while after the app is left.
        if (!CallLightingService.noticed && CallLightingState.isEnabled(context) && CallLightingPermission.granted(context)) {
            startCallLighting(context)
        }
        // A game the app was ended in the middle of still has its fan level on.
        if (!GameModeService.running && RuntimeState.prefs(context).contains(RuntimeState.GAME_FAN)) {
            runCatching { context.startService(Intent(context, GameModeService::class.java)) }
        }
    }

    fun stopCallLighting(context: Context) {
        AppNotice.stop(context, CallLightingService::class.java)
    }

    fun enqueueFanLedRestore(context: Context) {
        val request = OneTimeWorkRequestBuilder<FanLedRestoreWorker>()
            .setInitialDelay(1, TimeUnit.SECONDS)
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            "fan_led_manual_restore",
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    /** One that is up already is only told again, which Android never refuses. */
    private fun start(context: Context, service: Class<out Service>, running: Boolean) {
        if (running) context.startService(Intent(context, service)) else AppNotice.start(context, service)
    }

    private fun tryStart(context: Context, service: Class<out Service>, running: Boolean): Boolean =
        runCatching { start(context, service, running) }
            .onFailure { android.util.Log.w("RedmagicServices", "${service.simpleName} could not be started", it) }
            .isSuccess
}

