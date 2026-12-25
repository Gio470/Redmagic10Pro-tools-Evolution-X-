package com.elitedarkkaiser.redmagic

import android.content.Context

/** What the app has to remember past being ended, about things it is in the middle of. Never backed up. */
internal object RuntimeState {
    /** The fan as it was before the game: on, level, automatic, and the level the game was given. */
    const val GAME_FAN = "game_fan_before"
    /** The ringer mode the Magic Key changed. */
    const val RINGER = "magic_key_ringer_before"
    /** The start of the phone the triggers were last switched on in, by its number. */
    const val TRIGGERS_ON_BOOT = "triggers_on_boot"

    fun prefs(context: Context) = context.getSharedPreferences("runtime_state", Context.MODE_PRIVATE)
}
