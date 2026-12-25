package com.elitedarkkaiser.redmagic

import android.content.Context
import com.elitedarkkaiser.redmagic.state.LedState

internal object CallLightingState {
    const val PREFS = "redmagic_hw_controls_prefs"

    const val ENABLED_KEY = "call_lighting_enabled"
    const val ACTIVE_KEY = "call_lighting_active"
    const val PAUSE_FAN_DURING_CALLS_KEY = "call_lighting_pause_fan_during_calls"
    /** Set while a call has the fan stopped, which outlasts the option being switched off. */
    const val FAN_PAUSED_KEY = "call_lighting_fan_paused"
    const val PRE_CALL_FAN_ENABLED_KEY = "call_lighting_pre_call_fan_enabled"
    const val PRE_CALL_FAN_LEVEL_KEY = "call_lighting_pre_call_fan_level"

    const val INCOMING_FAN_ENABLED_KEY = "call_incoming_fan_led_enabled"
    const val INCOMING_FAN_EFFECT_KEY = "call_incoming_fan_led_effect"
    const val INCOMING_FAN_COLOR_KEY = "call_incoming_fan_led_color"

    const val INCOMING_LOGO_ENABLED_KEY = "call_incoming_logo_led_enabled"
    const val INCOMING_LOGO_EFFECT_KEY = "call_incoming_logo_led_effect"
    const val INCOMING_LOGO_COLOR_KEY = "call_incoming_logo_led_color"

    const val INCOMING_SHOULDER_ENABLED_KEY = "call_incoming_shoulder_led_enabled"
    const val INCOMING_SHOULDER_EFFECT_KEY = "call_incoming_shoulder_led_effect"
    const val INCOMING_SHOULDER_COLOR_KEY = "call_incoming_shoulder_led_color"

    const val CONNECTED_FAN_ENABLED_KEY = "call_connected_fan_led_enabled"
    const val CONNECTED_FAN_EFFECT_KEY = "call_connected_fan_led_effect"
    const val CONNECTED_FAN_COLOR_KEY = "call_connected_fan_led_color"

    const val CONNECTED_LOGO_ENABLED_KEY = "call_connected_logo_led_enabled"
    const val CONNECTED_LOGO_EFFECT_KEY = "call_connected_logo_led_effect"
    const val CONNECTED_LOGO_COLOR_KEY = "call_connected_logo_led_color"

    const val CONNECTED_SHOULDER_ENABLED_KEY = "call_connected_shoulder_led_enabled"
    const val CONNECTED_SHOULDER_EFFECT_KEY = "call_connected_shoulder_led_effect"
    const val CONNECTED_SHOULDER_COLOR_KEY = "call_connected_shoulder_led_color"

    fun isEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(ENABLED_KEY, false)
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(ENABLED_KEY, enabled)
            .apply()
    }

    fun isActive(context: Context): Boolean {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(ACTIVE_KEY, false)
    }

    fun setActive(context: Context, active: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(ACTIVE_KEY, active)
            .apply()
    }

    fun shouldPauseFanDuringCalls(context: Context): Boolean {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(PAUSE_FAN_DURING_CALLS_KEY, false)
    }

    fun setPauseFanDuringCalls(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(PAUSE_FAN_DURING_CALLS_KEY, enabled)
            .apply()
    }

    /** Whether a call that is going on has stopped the fan. */
    fun fanPaused(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return prefs.getBoolean(FAN_PAUSED_KEY, false) && prefs.getBoolean(ACTIVE_KEY, false)
    }

    /** Also how to have the call leave the fan as it is when it ends. */
    fun setFanPaused(context: Context, paused: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(FAN_PAUSED_KEY, paused).apply()
    }

    fun savePreCallFanState(context: Context, enabled: Boolean, level: Int) {
        val baseline = com.elitedarkkaiser.redmagic.parts.CoolingOverrides.snapshot(enabled, level)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(PRE_CALL_FAN_ENABLED_KEY, baseline.first)
            .putInt(PRE_CALL_FAN_LEVEL_KEY, baseline.second)
            .apply()
    }

    /** The fan as the call found it, and will put it back. */
    fun preCallFanState(context: Context): Pair<Boolean, Int> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return prefs.getBoolean(PRE_CALL_FAN_ENABLED_KEY, false) to prefs.getInt(PRE_CALL_FAN_LEVEL_KEY, 0)
    }

    /** For a fan that is set during the call, or a game that ends during it: this is what the call puts back. */
    fun replacePreCallFanState(context: Context, enabled: Boolean, level: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(PRE_CALL_FAN_ENABLED_KEY, enabled)
            .putInt(PRE_CALL_FAN_LEVEL_KEY, level)
            .apply()
    }

    fun restorePreCallFanState(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val wasEnabled = prefs.getBoolean(PRE_CALL_FAN_ENABLED_KEY, false)
        val level = prefs.getInt(PRE_CALL_FAN_LEVEL_KEY, 0)

        if (wasEnabled) {
            HardwareController.setFanLevel(level)
        } else {
            HardwareController.enableFan(false)
        }
        // Seen standing still during the call, it would be remembered as off.
        if (!isAutoFanEnabledStorage(context)) QuickControls.onFanObserved(context, if (wasEnabled) level else 0)
    }

    fun readLed(context: Context, enabledKey: String, effectKey: String, colorKey: String, defaultEffect: String, defaultColor: Int): LedState {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return LedState(
            enabled = prefs.getBoolean(enabledKey, false),
            effect = prefs.getString(effectKey, defaultEffect) ?: defaultEffect,
            color = prefs.getInt(colorKey, defaultColor)
        )
    }

    fun saveLed(context: Context, enabledKey: String, effectKey: String, colorKey: String, state: LedState) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(enabledKey, state.enabled)
            .putString(effectKey, state.effect)
            .putInt(colorKey, state.color)
            .apply()
    }
}

