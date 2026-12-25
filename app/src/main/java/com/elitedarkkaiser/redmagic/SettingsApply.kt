package com.elitedarkkaiser.redmagic

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.elitedarkkaiser.redmagic.crosshair.Crosshair
import com.elitedarkkaiser.redmagic.crosshair.CrosshairService
import com.elitedarkkaiser.redmagic.gametrigger.GameTrigger
import com.elitedarkkaiser.redmagic.gametrigger.TriggerEditorService
import com.elitedarkkaiser.redmagic.parts.PartsPrefs
import com.elitedarkkaiser.redmagic.parts.PerformanceProfile
import com.elitedarkkaiser.redmagic.parts.SeparationMode
import com.elitedarkkaiser.redmagic.storage.AppPrefs
import com.elitedarkkaiser.redmagic.ui.CardStyle
import com.elitedarkkaiser.redmagic.ui.GlassPrefs
import com.elitedarkkaiser.redmagic.ui.MotionPrefs
import com.elitedarkkaiser.redmagic.ui.Palette
import com.elitedarkkaiser.redmagic.ui.ThemePrefs
import com.elitedarkkaiser.redmagic.ui.UiHaptics
import com.elitedarkkaiser.redmagic.ui.UiSounds
import com.elitedarkkaiser.redmagic.ui.phone3d.PhoneLive
import com.elitedarkkaiser.redmagic.xposed.ControlCenterImport
import com.elitedarkkaiser.redmagic.xposed.GameAssistSettings
import com.elitedarkkaiser.redmagic.xposed.SoftwareControlsSettings
import com.elitedarkkaiser.redmagic.xposed.WindowModSettings
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Has the phone, and what the app holds in memory, follow the saved settings after many of them
 * have changed at once. All of it blocks on root shells: call it off the main thread.
 */
object SettingsApply {
    private const val TAG = "RedmagicSettings"
    private const val TGK = "native_tgk_profiles"

    /** One of these at a time: a reset and a restore would undo each other half way. */
    private val lock = Any()

    /**
     * Puts [contents] in place of the app's settings. Returns what could not be applied, for the
     * user. [onSaved] runs on the main thread once the settings are in and the phone is yet to
     * follow, for a screen that holds some of them.
     */
    fun restore(context: Context, contents: SettingsBackup.Contents, onSaved: () -> Unit): List<String> = synchronized(lock) {
        val app = context.applicationContext
        // A first-install reset still waiting for root would turn these off again.
        FreshInstallDefaults.keepUserChoice(app, "fan", "triggers", "magic_key")
        settle(app)
        val fanWas = isFanPowerEnabledStorage(app)
        val module = moduleFiles(app)
        SettingsBackup.restore(app, contents)
        step("screens") { onMain(onSaved) }
        ControlCenterImport.skip(app)
        val fan = when {
            contents.fanAutomatic && contents.fanOn -> QuickControls.FAN_AUTO
            contents.fanOn -> lastFanLevelStorage(app).coerceIn(1, 5).toString()
            // Already off, and on the stock system it may be running for reasons of its own.
            fanWas -> QuickControls.FAN_OFF
            else -> null
        }
        apply(app, fan, contents.gmsOptimizer, module) {
            val auto = app.getSharedPreferences("triggers", Context.MODE_PRIVATE).getBoolean("triggers_auto_start", false)
            when {
                contents.triggersOn || auto -> HardwareServiceActions.startTriggers(app)
                HardwareServiceActions.triggersWanted(app) -> HardwareServiceActions.stopTriggers(app)
            }
        }
    }

    /**
     * Switches every feature off and puts the phone back as it was. What each feature was set to
     * is kept. False if there was no root to do it with, and then nothing has changed.
     */
    fun turnEverythingOff(context: Context, onSaved: () -> Unit): Boolean = synchronized(lock) {
        val app = context.applicationContext
        if (!RootShell.hasRoot()) return false
        settle(app)
        fun edit(name: String, change: android.content.SharedPreferences.Editor.() -> Unit) =
            app.getSharedPreferences(name, Context.MODE_PRIVATE).edit().apply(change).commit()
        edit(AppPrefs.PREFS_NAME) {
            listOf(
                AppPrefs.FAN_LED_ENABLED, AppPrefs.LOGO_LED_ENABLED, AppPrefs.SHOULDER_LED_ENABLED,
                AppPrefs.GAME_MODE_MASTER_ENABLED, CallLightingState.ENABLED_KEY, ChargingLedState.ENABLED_KEY
            ).forEach { putBoolean(it, false) }
            putInt(MagicKeyRuntime.MODE, MagicKeyMode.DISABLED.value)
        }
        edit(PartsPrefs.NAME) {
            putString(PartsPrefs.PROFILE, PerformanceProfile.BALANCED.key)
            putString(PartsPrefs.SEPARATION, SeparationMode.OFF.key)
            listOf(PartsPrefs.TAP, PartsPrefs.LIFT, PartsPrefs.SCHEDULE, PartsPrefs.GAMES, PartsPrefs.FAST)
                .forEach { putBoolean(it, false) }
        }
        edit(TGK) { putBoolean("mapping_enabled", false) }
        edit("triggers") { putBoolean("triggers_auto_start", false) }
        Crosshair.setEnabled(app, false)
        edit("quick_controls") { putBoolean("enabled", false) }
        WindowModSettings.setEnabled(app, false)
        GameAssistSettings.setEnabled(app, false)
        SoftwareControlsSettings.setVolumeEnabled(app, false)
        SoftwareControlsSettings.setHideLauncher(app, false)

        step("screens") { onMain(onSaved) }

        apply(app, QuickControls.FAN_OFF, gmsOptimizer = false) {
            HardwareServiceActions.stopTriggers(app)
        }
        // Then what the switches leave behind, and anything one of them could not reach.
        UninstallCleanup.undoNow(app)
    }

    /** Closes what holds settings of its own and would save them over the new ones. */
    private fun settle(app: Context) = step("settle") {
        onMain {
            TriggerEditorService.close(app)
            // Puts the fan back as the game found it, on its way out.
            app.stopService(Intent(app, GameModeService::class.java))
        }
    }

    /** [moduleBefore] are the module's files that had settings in them until now. [triggers] runs on the main thread. */
    private fun apply(
        app: Context, fan: String?, gmsOptimizer: Boolean, moduleBefore: Set<String> = emptySet(), triggers: () -> Unit
    ): List<String> {
        val problems = mutableListOf<String>()
        step("looks") { onMain { reload(app) } }
        // The device controls and the Magic Key, whose services start or stop to match.
        step("device controls") { onMain { MagicKeyRuntime.configure(app, MagicKeyRuntime.mode(app)) } }
        if (fan != null) step("fan") { QuickControls.set(app, "fan", fan)?.let { problems += it } }
        step("lights") {
            onMain {
                HardwareServiceActions.startChargingMode(app)
                HardwareServiceActions.startFanLed(app)
            }
        }
        step("calls") {
            if (CallLightingState.isEnabled(app)) {
                if (CallLightingPermission.grantWithRoot(app)) onMain { HardwareServiceActions.startCallLighting(app) }
                else problems += "Call lighting needs the Phone permission."
            } else {
                // The fan has just been set as it is to be.
                CallLightingState.setFanPaused(app, false)
                onMain { HardwareServiceActions.endCallLighting(app) }
            }
        }
        step("games") { onMain { MasterSwitches.setGameModeEnabled(app, MasterSwitches.gameModeEnabled(app)) } }
        // Before the mapping, which has the sensors on for itself.
        step("triggers") { onMain(triggers) }
        step("mapping") { onMain { GameTrigger.refresh(app) } }
        step("module") { pushModule(app, moduleBefore) }
        step("overlays") {
            onMain {
                CrosshairService.sync(app)
                if (Crosshair.enabled(app)) Crosshair.ensureAccess(app) { }
                QuickControls.setEnabled(app, QuickControls.enabled(app))
            }
        }
        // Last: it can take a minute.
        step("optimizer") {
            if (PerfTweaksPrefs.getBoolean(app, PerfTweaksPrefs.KEY_GMS_OPTIMIZER) != gmsOptimizer) {
                if (PerfTweaks.setGmsOptimizer(app, gmsOptimizer)) {
                    if (gmsOptimizer) GmsOptimizerKeeper.sync(app) else GmsOptimizerKeeper.stop(app)
                } else problems += "GMS Optimizer couldn't be changed. Check root access."
            }
        }
        return problems
    }

    /** What the app keeps a copy of in memory. */
    private fun reload(app: Context) {
        LedBrightness.load(app)
        GlassPrefs.load(app)
        CardStyle.load(app)
        Palette.invalidate()
        MotionPrefs.reload()
        UiHaptics.reload()
        UiSounds.reload(app)
        PhoneLive.finishSet(app, ThemePrefs.phoneFinish(app))
    }

    private fun moduleFiles(app: Context): Set<String> =
        listOf("window_mods", "gameassist_mods", SoftwareControlsSettings.PREFS)
            .filterTo(HashSet()) { app.getSharedPreferences(it, Context.MODE_PRIVATE).all.isNotEmpty() }

    /** The files the module reads. Written only where its page has been used, on or off, now or [before]. */
    private fun pushModule(app: Context, before: Set<String>) {
        val files = before + moduleFiles(app)
        fun used(name: String) = name in files
        if (used("window_mods")) WindowModSettings.pushToDevice(app)
        if (used("gameassist_mods")) {
            GameAssistSettings.pushToDevice(app)
            if (DeviceCompatibility.isRedMagicOs(app)) {
                GameAssistSettings.forceStop(GameAssistSettings.PKG_GAME_ASSIST, GameAssistSettings.PKG_GAME_LAUNCHER)
            }
        }
        if (used(SoftwareControlsSettings.PREFS)) {
            SoftwareControlsSettings.pushVolume(app)
            SoftwareControlsSettings.pushLauncher(app)
        }
    }

    /** One part failing is no reason to leave the rest undone. */
    private fun step(name: String, work: () -> Unit) {
        runCatching(work).onFailure { Log.w(TAG, "Could not apply: $name", it) }
    }

    private fun onMain(work: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) return work()
        val done = CountDownLatch(1)
        var failure: Throwable? = null
        Handler(Looper.getMainLooper()).post {
            failure = runCatching(work).exceptionOrNull()
            done.countDown()
        }
        done.await(10, TimeUnit.SECONDS)
        failure?.let { throw it }
    }
}
