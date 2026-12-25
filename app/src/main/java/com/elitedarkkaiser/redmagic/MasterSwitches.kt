package com.elitedarkkaiser.redmagic

import android.content.Context
import com.elitedarkkaiser.redmagic.storage.AppPrefs

/** Game Mode's master switch, and what the Magic Key goes back to when its own is turned on again. */
object MasterSwitches {

    private fun prefs(context: Context) =
        context.getSharedPreferences(AppPrefs.PREFS_NAME, Context.MODE_PRIVATE)

    // ---- Game Mode -----------------------------------------------------------------------

    /** Fresh installs leave game-mode automation off until the user enables it. */
    fun gameModeEnabled(context: Context): Boolean =
        prefs(context).getBoolean(AppPrefs.GAME_MODE_MASTER_ENABLED, false)

    /** [refused] runs on the main thread if Game Mode could not get the access it needs, and is off again. */
    fun setGameModeEnabled(context: Context, enabled: Boolean, refused: () -> Unit = {}) {
        prefs(context).edit().putBoolean(AppPrefs.GAME_MODE_MASTER_ENABLED, enabled).apply()
        if (!enabled) {
            context.stopService(android.content.Intent(context, GameModeService::class.java))
            return
        }
        val app = context.applicationContext
        GameModeActions.ensureAccess(app) { ready ->
            if (ready || !gameModeEnabled(app)) return@ensureAccess
            prefs(app).edit().putBoolean(AppPrefs.GAME_MODE_MASTER_ENABLED, false).apply()
            com.elitedarkkaiser.redmagic.ui.UiToast.error(app, "Couldn't turn on Game Mode. Check root access.")
            refused()
        }
    }

    // ---- Magic Key -----------------------------------------------------------------------

    /**
     * The action to go back to when the Magic Key's master switch is turned on again.
     *
     * The device has one setting for both "what the key does" and "the key does nothing", so
     * switching off is destructive -- without remembering the last real action, switching back on
     * would have nothing to restore and the user would have to pick again.
     */
    fun lastMagicKeyMode(context: Context): String =
        prefs(context).getString(AppPrefs.MAGIC_KEY_LAST_MODE, null) ?: "Camera"

    fun setLastMagicKeyMode(context: Context, mode: String) {
        if (mode.isBlank() || mode == "Disabled" || mode == "Unknown") return
        prefs(context).edit().putString(AppPrefs.MAGIC_KEY_LAST_MODE, mode).apply()
    }
}

