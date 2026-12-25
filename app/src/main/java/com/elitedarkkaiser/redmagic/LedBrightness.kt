package com.elitedarkkaiser.redmagic

import android.content.Context
import com.elitedarkkaiser.redmagic.storage.AppPrefs
import com.elitedarkkaiser.redmagic.ui.phone3d.PhoneLive
import java.util.concurrent.ConcurrentHashMap

/**
 * How bright each of the phone's lights is, in percent. One level per light, whichever feature is
 * lighting it: [HardwareController] asks here on every write.
 */
internal object LedBrightness {
    enum class Zone(val key: String) {
        FAN(AppPrefs.FAN_LED_BRIGHTNESS),
        LOGO(AppPrefs.LOGO_LED_BRIGHTNESS),
        TRIGGERS(AppPrefs.SHOULDER_LED_BRIGHTNESS)
    }

    const val MIN = 10
    const val FULL = 100

    private val levels = ConcurrentHashMap<Zone, Int>()

    /** The effect [zone] was last saved with. */
    fun effect(context: Context, zone: Zone): String = saved(context, zone).effect

    private fun saved(context: Context, zone: Zone) = when (zone) {
        Zone.FAN -> savedFanLedStateStorage(context)
        Zone.LOGO -> savedLogoLedStateStorage(context)
        Zone.TRIGGERS -> savedShoulderLedStateStorage(context)
    }

    /** Once, as the app starts, so that no write has to wait for a preference file. */
    fun load(context: Context) {
        val prefs = context.getSharedPreferences(AppPrefs.PREFS_NAME, Context.MODE_PRIVATE)
        Zone.entries.forEach { levels[it] = prefs.getInt(it.key, FULL).coerceIn(MIN, FULL) }
    }

    fun level(zone: Zone): Int = levels[zone] ?: FULL

    fun set(context: Context, zone: Zone, percent: Int) {
        val level = percent.coerceIn(MIN, FULL)
        levels[zone] = level
        context.getSharedPreferences(AppPrefs.PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putInt(zone.key, level).apply()
        PhoneLive.brightnessSet()
    }

    /**
     * Puts [zone]'s new level on the light, if it is on. False if the light could not be dimmed.
     * Blocks on a root shell, so not for the main thread. A colour rotation is left alone: its next
     * step is written at the new level anyway.
     */
    fun reapply(context: Context, zone: Zone): Boolean {
        val state = saved(context, zone)
        if (!state.enabled) return true
        val wrote = when (zone) {
            Zone.FAN -> when {
                state.color == FanLedCycle.CYCLE_COLOR -> return true
                state.effect.startsWith("preset:") ->
                    HardwareController.setFanLedStockPreset(state.effect.removePrefix("preset:"))
                else -> HardwareController.setFanLedEffect(state.effect, state.color)
            }
            Zone.LOGO -> HardwareController.setLogoLedEffect(state.effect, state.color)
            Zone.TRIGGERS -> HardwareController.setShoulderLedEffect(state.effect, state.color)
        }
        return wrote && !HardwareController.dimmingFailed(zone)
    }
}
