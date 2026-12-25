package com.elitedarkkaiser.redmagic

import android.content.Context
import com.elitedarkkaiser.redmagic.state.LedState
import com.elitedarkkaiser.redmagic.storage.AppPrefs

/** The fan, logo and trigger lights as they are set on their own pages. */
internal object NormalLights {
    enum class Light { FAN, LOGO, TRIGGERS }

    /** Which lights were on when they were last all switched off together, a bit for each. */
    private const val BEFORE = "quick_menu_lights"

    fun saved(context: Context, light: Light): LedState = when (light) {
        Light.FAN -> savedFanLedStateStorage(context)
        Light.LOGO -> savedLogoLedStateStorage(context)
        Light.TRIGGERS -> savedShoulderLedStateStorage(context)
    }

    /** Whether any of them is switched on. */
    fun wanted(context: Context): Boolean = Light.entries.any { saved(context, it).enabled }

    /** Saves [light] as on or off, and keeps what it is set to. Writes nothing to the phone. */
    fun switch(context: Context, light: Light, on: Boolean) {
        val state = saved(context, light).copy(enabled = on)
        when (light) {
            Light.FAN -> saveFanLedStateStorage(context, state)
            Light.LOGO -> saveLogoLedStateStorage(context, state)
            Light.TRIGGERS -> saveShoulderLedStateStorage(context, state)
        }
    }

    /**
     * Saves every light as off, or the ones that were on when they were last switched off here as
     * on. Writes nothing to the phone.
     */
    fun switchAll(context: Context, on: Boolean) {
        val prefs = context.getSharedPreferences(AppPrefs.PREFS_NAME, Context.MODE_PRIVATE)
        val before = Light.entries.sumOf { if (saved(context, it).enabled) 1 shl it.ordinal else 0 }
        if (!on && before != 0) prefs.edit().putInt(BEFORE, before).apply()
        val which = if (on) prefs.getInt(BEFORE, 7).takeIf { it in 1..7 } ?: 7 else 0
        Light.entries.forEach { switch(context, it, which and (1 shl it.ordinal) != 0) }
    }

    /**
     * Writes all three, whoever has the lights: callers look at that first. The colour rotation is
     * left to [FanLedService], which runs it. False if one of them could not be written.
     */
    fun write(context: Context): Boolean = Light.entries.map { write(context, it) }.all { it }

    /** The same for one of them. */
    fun write(context: Context, light: Light): Boolean {
        val state = saved(context, light)
        return when (light) {
            Light.FAN -> when {
                !state.enabled -> HardwareController.turnFanLedOff()
                state.color == FanLedCycle.CYCLE_COLOR -> true
                state.effect.startsWith("preset:") -> {
                    HardwareController.setFanLedStockPreset(state.effect.removePrefix("preset:"))
                    true
                }
                else -> HardwareController.setFanLedEffect(state.effect, state.color)
            }
            Light.LOGO -> if (state.enabled) HardwareController.setLogoLedEffect(state.effect, state.color)
            else HardwareController.turnLogoLedOff()
            Light.TRIGGERS -> if (state.enabled) HardwareController.setShoulderLedEffect(state.effect, state.color)
            else HardwareController.turnShoulderLedOff()
        }
    }
}
