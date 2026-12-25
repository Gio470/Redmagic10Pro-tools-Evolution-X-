package com.elitedarkkaiser.redmagic

import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.IBinder
import android.os.Looper

class GameModeService : Service() {

    companion object {
        /**
         * The fan level the running game was given, which automatic fan control only goes above.
         * 0 without a game, and -1 for one that is to have the fan off.
         */
        @Volatile var heldFanLevel = 0
            private set

        @Volatile var running = false
            private set

        /** Sent once something other than the game has come up, to look sooner whether it was left. */
        const val LOOK_SOON = "look_soon"
        private const val LOOK_SOON_MS = 3_000L
    }

    private val handler = Handler(Looper.getMainLooper())
    private var gameModeActiveFor: String? = null
    private var gameModeApplyPendingFor: String? = null

    /** The last look found each of the game's screens gone. Kept, as one look goes back only so far. */
    private var gameLeft = false

    /** Whether the fan ran before the game, and at what level, to be put back after it. */
    private var fanBefore: Pair<Boolean, Int>? = null

    /** Whether that was automatic fan control's doing and not the user's. */
    private var autoBefore = false

    /** The level the game's profile gave the fan, 0 for off. */
    private var fanGiven = 0

    /** The game that level was given to. */
    private var fanGivenTo: String? = null

    /** [fanBefore] is from before the app was ended in the middle of a game. */
    private var fanBeforeLoaded = false
    private var pollingPausedForScreenOff = false

    private val activeGamePollMs = 120_000L

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    pollingPausedForScreenOff = true
                    handler.removeCallbacks(pollRunnable)

                    if (gameModeActiveFor != null) {
                        restoreNormalProfile()
                        LedOwnership.gameModeHasLights = false
                        gameModeActiveFor = null
                    }

                    android.util.Log.i("RedmagicGameMode", "screen off: paused game mode polling")
                }

                Intent.ACTION_SCREEN_ON,
                Intent.ACTION_USER_PRESENT -> {
                    pollingPausedForScreenOff = false
                    android.util.Log.i("RedmagicGameMode", "screen on/unlock: waiting for foreground app event")
                }
            }
        }
    }

    private val pollRunnable = object : Runnable {
        override fun run() {
            try {
                val currentPkg = getForegroundPackageName()
                val tracked = getSavedGamePackagesStorage(this@GameModeService)

                if (!currentPkg.isNullOrBlank() && tracked.contains(currentPkg)) {
                    if (gameModeActiveFor != currentPkg) {
                        gameModeActiveFor = currentPkg
                        gameLeft = false
                        LedOwnership.gameModeHasLights = true
                        applyGameModeProfile()
                    } else if (
                        gameModeApplyPendingFor == currentPkg &&
                        HardwareScreenPolicy.isScreenInteractive(this@GameModeService)
                    ) {
                        applyGameModeProfile()
                    }
                } else if (!currentPkg.isNullOrBlank()) {
                    if (gameModeActiveFor != null) {
                        restoreNormalProfile()
                        LedOwnership.gameModeHasLights = false
                        gameModeActiveFor = null
                    }
                }
            } catch (_: Throwable) {
            } finally {
                if (!pollingPausedForScreenOff && gameModeActiveFor != null) {
                    handler.postDelayed(this, activeGamePollMs)
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        running = true
        loadFanBefore()
        ChargingLedRecovery.repairStaleChargingOwnership(this)

        registerReceiver(
            screenReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            }
        )

        // No idle polling here. GameMode starts from an explicit foreground app event.
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val pkg = intent?.getStringExtra("foreground_pkg")
        if (!pkg.isNullOrBlank()) {
            handleForegroundPackage(pkg)
        } else if (gameModeActiveFor == null) {
            // Only here to put back the fan of a game the app was ended in the middle of.
            restoreFan()
            stopSelf(startId)
        } else if (intent?.getBooleanExtra(LOOK_SOON, false) == true) {
            handler.removeCallbacks(pollRunnable)
            handler.postDelayed(pollRunnable, LOOK_SOON_MS)
        } else {
            gameModeApplyPendingFor = gameModeActiveFor
            handler.removeCallbacks(pollRunnable)
            handler.post(pollRunnable)
        }

        return START_NOT_STICKY
    }

    private fun handleForegroundPackage(currentPkg: String) {
        if (pollingPausedForScreenOff) return

        val tracked = getSavedGamePackagesStorage(this)
        if (!tracked.contains(currentPkg)) return

        handler.removeCallbacks(pollRunnable)
        gameLeft = false

        if (gameModeActiveFor != currentPkg) {
            gameModeActiveFor = currentPkg
            LedOwnership.gameModeHasLights = true
            applyGameModeProfile()
        } else if (
            gameModeApplyPendingFor == currentPkg &&
            HardwareScreenPolicy.isScreenInteractive(this)
        ) {
            applyGameModeProfile()
        }

        handler.postDelayed(pollRunnable, activeGamePollMs)
    }

    override fun onDestroy() {
        running = false
        handler.removeCallbacks(pollRunnable)
        runCatching { unregisterReceiver(screenReceiver) }

        if (gameModeActiveFor != null) {
            restoreNormalProfile()
            LedOwnership.gameModeHasLights = false
            gameModeActiveFor = null
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun getForegroundPackageName(): String? {
        val usm = getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val end = System.currentTimeMillis()
        // Back past the last look, or a game left just after it would never be seen to have been.
        val start = end - (activeGamePollMs + 15_000L)

        val events = usm.queryEvents(start, end)
        val event = UsageEvents.Event()
        var lastForeground: String? = null
        // The game's own screens. An app in a small window over it is the last to have come up, and
        // the game is still there: it has been left once each of its screens has gone away.
        val game = gameModeActiveFor
        val gameScreens = mutableSetOf<String>()
        var gameScreenLeft = false

        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (game != null && event.packageName == game) {
                when (event.eventType) {
                    UsageEvents.Event.ACTIVITY_RESUMED -> gameScreens.add(event.className.orEmpty())
                    UsageEvents.Event.ACTIVITY_PAUSED,
                    UsageEvents.Event.ACTIVITY_STOPPED -> {
                        gameScreens.remove(event.className.orEmpty())
                        gameScreenLeft = true
                    }
                }
            }
            if (event.eventType == UsageEvents.Event.ACTIVITY_RESUMED) {
                val pkg = event.packageName
                if (!pkg.isNullOrBlank() && !shouldIgnorePackage(pkg)) {
                    lastForeground = pkg
                }
            }
        }

        if (gameScreens.isNotEmpty()) gameLeft = false else if (gameScreenLeft) gameLeft = true
        if (game != null && !gameLeft) return game
        return lastForeground
    }

    private fun shouldIgnorePackage(pkg: String): Boolean {
        if (pkg == packageName) return true
        if (pkg == "com.android.systemui") return true
        return false
    }

    private fun getProfileForPackage(pkg: String): Map<String, Any> {
        val prefs = getSharedPreferences("redmagic_hw_controls_prefs", Context.MODE_PRIVATE)
        val json = prefs.getString("game_profile_$pkg", null) ?: return emptyMap()

        return try {
            val obj = org.json.JSONObject(json)
            mapOf(
                "fanEnabled" to obj.optBoolean("fanEnabled", true),
                "fanLevel" to obj.optInt("fanLevel", 3),
                "fanLedEnabled" to obj.optBoolean("fanLedEnabled", true),
                "fanLedEffect" to obj.optString("fanLedEffect", "steady"),
                "fanLedColor" to obj.optInt("fanLedColor", 5),
                "fanLedModeType" to obj.optString("fanLedModeType", "basic"),
                "fanLedPresetValue" to obj.optString("fanLedPresetValue", ""),
                "logoLedEnabled" to obj.optBoolean("logoLedEnabled", true),
                "logoLedEffect" to obj.optString("logoLedEffect", "steady"),
                "logoLedColor" to obj.optInt("logoLedColor", 1),
                "shoulderLedEnabled" to obj.optBoolean("shoulderLedEnabled", true),
                "shoulderLedEffect" to obj.optString("shoulderLedEffect", "breathe"),
                "shoulderLedColor" to obj.optInt("shoulderLedColor", 8)
            )
        } catch (_: Throwable) {
            emptyMap()
        }
    }
    private fun applyGameModeProfile() {
        if (HardwareScreenPolicy.blockNormalLedsWhileScreenOff(this, "game-mode-apply-screen-off")) return
        val prefs = getSharedPreferences("redmagic_hw_controls_prefs", Context.MODE_PRIVATE)
        val pkg = gameModeActiveFor ?: return
        val profile = getProfileForPackage(pkg)

        // Before looking at who has the lights: charging and calls keep only those.
        giveFan(
            pkg,
            enabled = profile["fanEnabled"] as? Boolean ?: prefs.getBoolean("game_mode_fan_enabled", true),
            level = profile["fanLevel"] as? Int ?: prefs.getInt("game_mode_fan_level", 3)
        )

        if (!LedOwnership.canGameModeApply(this)) {
            android.util.Log.i(
                "RedmagicLedOwnership",
                "GameModeService skipped game LED apply because owner=${LedOwnership.current(this)}"
            )
            return
        }
        gameModeApplyPendingFor = null

        val fanLedEnabled = profile["fanLedEnabled"] as? Boolean ?: prefs.getBoolean("game_mode_fan_led_enabled", true)
        val fanLedEffect = profile["fanLedEffect"] as? String ?: prefs.getString("game_mode_fan_led_effect", "steady") ?: "steady"
        val fanLedColor = profile["fanLedColor"] as? Int ?: prefs.getInt("game_mode_fan_led_color", 5)
        val fanLedModeType = profile["fanLedModeType"] as? String ?: "basic"
        val fanLedPresetValue = profile["fanLedPresetValue"] as? String ?: ""

        val logoLedEnabled = profile["logoLedEnabled"] as? Boolean ?: prefs.getBoolean("game_mode_logo_led_enabled", true)
        val logoLedEffect = profile["logoLedEffect"] as? String ?: prefs.getString("game_mode_logo_led_effect", "steady") ?: "steady"
        val logoLedColor = profile["logoLedColor"] as? Int ?: prefs.getInt("game_mode_logo_led_color", 1)

        val shoulderLedEnabled = profile["shoulderLedEnabled"] as? Boolean ?: prefs.getBoolean("game_mode_shoulder_led_enabled", true)
        val shoulderLedEffect = profile["shoulderLedEffect"] as? String ?: prefs.getString("game_mode_shoulder_led_effect", "breathe") ?: "breathe"
        val shoulderLedColor = profile["shoulderLedColor"] as? Int ?: prefs.getInt("game_mode_shoulder_led_color", 8)

        if (fanLedEnabled) {
            if (fanLedModeType == "preset" && fanLedPresetValue.isNotBlank()) {
                HardwareController.setFanLedStockPreset(fanLedPresetValue)
            } else if (fanLedEffect.startsWith("preset:")) {
                HardwareController.setFanLedStockPreset(fanLedEffect.removePrefix("preset:"))
            } else {
                HardwareController.setFanLedEffect(fanLedEffect, fanLedColor)
            }
        } else {
            HardwareController.turnFanLedOff()
        }

        if (logoLedEnabled) HardwareController.setLogoLedEffect(logoLedEffect, logoLedColor)
        else HardwareController.turnLogoLedOff()

        if (shoulderLedEnabled) HardwareController.setShoulderLedEffect(shoulderLedEffect, shoulderLedColor)
        else HardwareController.turnShoulderLedOff()

        android.util.Log.i(
            "RedmagicGameMode",
            "apply pkg=$pkg fan=$fanLedEnabled/$fanLedEffect/$fanLedColor logo=$logoLedEnabled/$logoLedEffect/$logoLedColor shoulder=$shoulderLedEnabled/$shoulderLedEffect/$shoulderLedColor"
        )
    }

    /** Gives the fan the game's level, once: one chosen by hand after that is left alone. */
    private fun giveFan(pkg: String, enabled: Boolean, level: Int) {
        // The call has the fan stopped, and has the game come back here once it is over.
        if (CallLightingState.fanPaused(this)) return
        val given = if (enabled) level.coerceIn(0, 5) else 0
        if (fanGivenTo == pkg && fanGiven == given) return

        if (fanBeforeLoaded) {
            fanBeforeLoaded = false
            // Changed since the app was ended, so what it was before that no longer counts.
            if (levelOf(com.elitedarkkaiser.redmagic.parts.CoolingOverrides.readChosen()) != fanGiven) fanBefore = null
        }
        // Once: from one game straight into another, it is still what it was before the first.
        if (fanBefore == null) {
            val fan = HardwareController.readFanStatus()
            fanBefore = com.elitedarkkaiser.redmagic.parts.CoolingOverrides.snapshot(fan.enabled, fan.level ?: 0)
            autoBefore = isAutoFanEnabledStorage(this)
        }

        fanGivenTo = pkg
        fanGiven = given
        heldFanLevel = if (enabled) given else -1
        saveFanBefore()
        AppNotice.refresh(this)
        if (enabled) HardwareController.setFanLevel(given) else HardwareController.enableFan(false)
        // Automatic control may want more than that already, or still have the fan on.
        if (AutoFanService.running) HardwareServiceActions.resumeAutoFan(this) else AutoFanService.fanMoved = true
    }

    private fun saveFanBefore() {
        val (on, level) = fanBefore ?: return
        RuntimeState.prefs(this).edit()
            .putString(RuntimeState.GAME_FAN, "$on,$level,$autoBefore,$fanGiven").apply()
    }

    private fun loadFanBefore() {
        val saved = RuntimeState.prefs(this).getString(RuntimeState.GAME_FAN, null)?.split(',') ?: return
        if (saved.size != 4) return
        fanBefore = saved[0].toBoolean() to (saved[1].toIntOrNull() ?: 0)
        autoBefore = saved[2].toBoolean()
        fanGiven = saved[3].toIntOrNull() ?: 0
        fanBeforeLoaded = true
    }

    /**
     * Puts the fan back as it was before the game, if the game's profile ever set it, and if it is
     * still as the profile set it: a level chosen by hand since then is left alone.
     */
    private fun restoreFan() {
        heldFanLevel = 0
        AppNotice.refresh(this)
        fanGivenTo = null
        val (on, level) = fanBefore ?: return
        fanBefore = null
        fanBeforeLoaded = false
        RuntimeState.prefs(this).edit().remove(RuntimeState.GAME_FAN).apply()
        // Automatic control was switched off during the game: the fan is as the user left it, and
        // where automatic control had it before is nobody's choice any more.
        if (autoBefore && !isAutoFanEnabledStorage(this)) return
        if (CallLightingState.fanPaused(this)) {
            if (levelOf(CallLightingState.preCallFanState(this)) == fanGiven) {
                CallLightingState.replacePreCallFanState(this, on, level)
                rememberFan(on, level)
            }
            return
        }
        // Either way, for Auto fan to set its own level again.
        AutoFanService.fanMoved = true
        if (levelOf(com.elitedarkkaiser.redmagic.parts.CoolingOverrides.readChosen()) != fanGiven) return
        if (on) HardwareController.setFanLevel(level) else HardwareController.enableFan(false)
        rememberFan(on, level)
    }

    /** With the app open during the game, the game's fan was saved as the one chosen by hand. */
    private fun rememberFan(on: Boolean, level: Int) {
        if (isAutoFanEnabledStorage(this)) return
        saveFanPowerEnabledStorage(this, on)
        QuickControls.onFanObserved(this, if (on) level else 0)
    }

    private fun levelOf(fan: Pair<Boolean, Int>): Int = if (fan.first) fan.second else 0

    private fun restoreNormalProfile() {
        // First, and whether or not the screen is on: what follows holds back only the lights.
        restoreFan()
        // Charging's lights, or a call's, are not the game's to change. The normal ones come back
        // by themselves after those.
        if (!LedOwnership.canGameModeApply(this)) return
        // With the screen off this switches the game's lights off.
        if (LedScreenPolicy.blockNonChargingLedWriteIfScreenOff(this, "game-mode-restore-normal")) return

        if (LedPreview.isActive) return
        NormalLights.write(this)
        // The rotation carries on by itself once the game has let go of the lights.
        HardwareServiceActions.ensureFanLed(this)
        android.util.Log.i("RedmagicGameMode", "game over: normal lights are back")
    }
}
