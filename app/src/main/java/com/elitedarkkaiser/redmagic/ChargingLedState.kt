package com.elitedarkkaiser.redmagic

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager

internal object ChargingLedState {
    const val PREFS = "redmagic_hw_controls_prefs"

    const val ENABLED_KEY = "charging_led_enabled"
    const val ACTIVE_KEY = "charging_led_active"

    const val FAN_ENABLED_KEY = "charging_fan_led_enabled"
    const val FAN_EFFECT_KEY = "charging_fan_led_effect"
    const val FAN_COLOR_KEY = "charging_fan_led_color"

    const val LOGO_ENABLED_KEY = "charging_logo_led_enabled"
    const val LOGO_EFFECT_KEY = "charging_logo_led_effect"
    const val LOGO_COLOR_KEY = "charging_logo_led_color"

    const val SHOULDER_ENABLED_KEY = "charging_shoulder_led_enabled"
    const val SHOULDER_EFFECT_KEY = "charging_shoulder_led_effect"
    const val SHOULDER_COLOR_KEY = "charging_shoulder_led_color"

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(ENABLED_KEY, enabled)
            .apply()
    }

    fun saveProfile(
        context: Context,
        enabledKey: String,
        effectKey: String,
        colorKey: String,
        enabled: Boolean,
        effect: String,
        color: Int
    ) {
        val savedColor = if (
            effectKey == FAN_EFFECT_KEY &&
            effect.startsWith("preset:")
        ) {
            -1
        } else {
            color
        }

        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(enabledKey, enabled)
            .putString(effectKey, effect)
            .putInt(colorKey, savedColor)
            .apply()
    }

    fun isEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(ENABLED_KEY, false)
    }

    fun setActive(context: Context, active: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(ACTIVE_KEY, active)
            .apply()
    }

    fun isActive(context: Context): Boolean {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(ACTIVE_KEY, false)
    }

    /** Whether the charger is in. Not whether the battery takes any: charge separation has it idle. */
    fun isChargingNow(context: Context): Boolean {
        val battery = context.applicationContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        return (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
    }

    fun applyChargingProfile(context: Context) {
        if (LedPreview.isActive) return
        val fan = CallLightingState.readLed(context, FAN_ENABLED_KEY, FAN_EFFECT_KEY, FAN_COLOR_KEY, "steady", 5)
        val logo = CallLightingState.readLed(context, LOGO_ENABLED_KEY, LOGO_EFFECT_KEY, LOGO_COLOR_KEY, "steady", 1)
        val shoulder = CallLightingState.readLed(
            context, SHOULDER_ENABLED_KEY, SHOULDER_EFFECT_KEY, SHOULDER_COLOR_KEY, "breathe", 8
        )

        LedPreview.apply(LiveLedPreview.Zone.FAN, fan)
        LedPreview.apply(LiveLedPreview.Zone.LOGO, logo)
        LedPreview.apply(LiveLedPreview.Zone.SHOULDER, shoulder)
    }
}

