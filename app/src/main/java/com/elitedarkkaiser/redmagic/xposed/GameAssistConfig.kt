package com.elitedarkkaiser.redmagic.xposed

/**
 * The config the GameAssist/GameSpace hooks read, and where it lives.
 *
 * Ported from khanhnguyen9872/NubiaToolkit, which reads its settings through a ContentProvider
 * (its hooks and its UI are the same app, so the provider is just IPC to itself). Here the hooks
 * run inside `cn.nubia.gameassist` and `cn.nubia.gamelauncher` -- both a different app than this
 * one -- so a provider call would need a manifest-declared cross-app query the target apps have no
 * reason to grant. A world-readable file under /data/local/tmp sidesteps that the same way
 * [DisplayDensity]'s watchdog script does: any app process can open a path it already knows, no
 * provider or permission grant required.
 */
object GameAssistConfig {
    const val CONFIG_PATH = "/data/local/tmp/rmcc_gameassist_mods.conf"

    /** Master switch: off means every tweak below stands down and GameAssist behaves as stock. */
    const val KEY_ENABLED = "enabled"
    const val KEY_NO_KILL = "no_kill"
    const val KEY_GLOBAL_GAME_MODE = "global_game_mode"
    const val KEY_HIDE_ENERGY_CUBE = "hide_energy_cube"
    const val KEY_SUPER_RESOLUTION = "super_resolution"
    const val KEY_WATERMARK_LENGTH = "watermark_length"
    const val KEY_SMALL_WINDOW = "small_window"

    const val DEFAULT_ENABLED = false
    const val DEFAULT_NO_KILL = false
    const val DEFAULT_GLOBAL_GAME_MODE = false
    const val DEFAULT_HIDE_ENERGY_CUBE = false
    const val DEFAULT_SUPER_RESOLUTION = false
    const val DEFAULT_WATERMARK_LENGTH = false
    const val DEFAULT_SMALL_WINDOW = false

    fun serialize(
        enabled: Boolean,
        noKill: Boolean,
        globalGameMode: Boolean,
        hideEnergyCube: Boolean,
        superResolution: Boolean,
        watermarkLength: Boolean,
        smallWindow: Boolean
    ): String =
        buildString {
            append("# Written by Redmagic Tools. Read by its Xposed hooks.\n")
            append("$KEY_ENABLED=$enabled\n")
            append("$KEY_NO_KILL=$noKill\n")
            append("$KEY_GLOBAL_GAME_MODE=$globalGameMode\n")
            append("$KEY_HIDE_ENERGY_CUBE=$hideEnergyCube\n")
            append("$KEY_SUPER_RESOLUTION=$superResolution\n")
            append("$KEY_WATERMARK_LENGTH=$watermarkLength\n")
            append("$KEY_SMALL_WINDOW=$smallWindow\n")
        }
}
