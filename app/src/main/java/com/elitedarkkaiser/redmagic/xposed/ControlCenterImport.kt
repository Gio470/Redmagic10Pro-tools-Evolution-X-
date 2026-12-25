package com.elitedarkkaiser.redmagic.xposed

import android.content.Context
import com.elitedarkkaiser.redmagic.RootShell

/**
 * Takes over the settings Redmagic Control Center left on the phone. These features were that
 * app's, and the files its hooks read are the ones this app's read, so without this the tab would
 * show everything off while the hooks went by what is still in the files.
 */
object ControlCenterImport {
    private const val PREFS = "control_center_import"
    private const val DONE = "done"
    private const val MARK = "@@NEXT@@"

    /** Not to be done any more: settings have been put in place that are newer than what it would find. */
    fun skip(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(DONE, true).commit()
    }

    /** Blocking: a root shell the first time, and nothing after. True if any setting was taken over. */
    @Synchronized
    fun run(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(DONE, false)) return false
        // The marks come back even with no file there; without them there was no root to ask.
        val out = RootShell.execForOutput(
            "cat '${WindowModConfig.CONFIG_PATH}' 2>/dev/null; echo; echo '$MARK'; " +
                "cat '${GameAssistConfig.CONFIG_PATH}' 2>/dev/null; echo; echo '$MARK'; " +
                "cat '${SoftwareControlsConfig.VOLUME_PATH}' 2>/dev/null"
        )?.split(MARK)
        if (out == null || out.size != 3) return false

        val windows = WindowModConfig.parse(out[0])
        val games = WindowModConfig.parse(out[1])
        val volume = WindowModConfig.parse(out[2])
        fun on(values: Map<String, String>, key: String) = values[key] == "true"

        if (windows.isNotEmpty()) {
            WindowModSettings.setEnabled(context, on(windows, WindowModConfig.KEY_ENABLED))
            WindowModSettings.setAllowAnyApp(context, on(windows, WindowModConfig.KEY_ALLOW_ANY_APP))
            WindowModSettings.setKeepMiniInteractive(context, on(windows, WindowModConfig.KEY_KEEP_MINI_INTERACTIVE))
            WindowModSettings.setKeepDropPosition(context, on(windows, WindowModConfig.KEY_KEEP_DROP_POSITION))
            WindowModSettings.setAllowOffscreen(context, on(windows, WindowModConfig.KEY_ALLOW_OFFSCREEN))
            WindowModSettings.setNoDragToSplit(context, on(windows, WindowModConfig.KEY_NO_DRAG_TO_SPLIT))
            windows[WindowModConfig.KEY_WINDOW_LIMIT]?.toIntOrNull()?.let {
                WindowModSettings.setWindowLimit(context, it.coerceIn(0, WindowModConfig.MAX_WINDOW_LIMIT))
            }
        }
        if (games.isNotEmpty()) {
            GameAssistSettings.setEnabled(context, on(games, GameAssistConfig.KEY_ENABLED))
            GameAssistSettings.setNoKill(context, on(games, GameAssistConfig.KEY_NO_KILL))
            GameAssistSettings.setGlobalGameMode(context, on(games, GameAssistConfig.KEY_GLOBAL_GAME_MODE))
            GameAssistSettings.setHideEnergyCube(context, on(games, GameAssistConfig.KEY_HIDE_ENERGY_CUBE))
            GameAssistSettings.setSuperResolution(context, on(games, GameAssistConfig.KEY_SUPER_RESOLUTION))
            GameAssistSettings.setWatermarkLength(context, on(games, GameAssistConfig.KEY_WATERMARK_LENGTH))
            GameAssistSettings.setSmallWindow(context, on(games, GameAssistConfig.KEY_SMALL_WINDOW) &&
                !on(games, GameAssistConfig.KEY_SUPER_RESOLUTION))
        }
        if (volume.isNotEmpty()) {
            SoftwareControlsSettings.setVolumeEnabled(context, on(volume, SoftwareControlsConfig.VOLUME_ENABLED))
            volume[SoftwareControlsConfig.VOLUME_STEP]?.toIntOrNull()?.let {
                SoftwareControlsSettings.setVolumeStep(context, it)
            }
        }
        // The switch and not the launcher, which goes by the Home app until one is picked here.
        val hidden = SoftwareControlsConfig.launcherState(context).enabled
        if (hidden) SoftwareControlsSettings.setHideLauncher(context, true)
        prefs.edit().putBoolean(DONE, true).commit()
        return windows.isNotEmpty() || games.isNotEmpty() || volume.isNotEmpty() || hidden
    }
}
