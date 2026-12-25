package com.elitedarkkaiser.redmagic

import android.content.Context
import com.elitedarkkaiser.redmagic.storage.AppPrefs

/** Cached "last known" fan power state — corrected against the live sysfs read every refresh
 *  cycle, same as the root-access cache, so it stays a fresh mirror rather than a one-way ratchet. */
fun isFanPowerEnabledStorage(context: Context): Boolean {
    return context
        .getSharedPreferences(AppPrefs.PREFS_NAME, Context.MODE_PRIVATE)
        .getBoolean(AppPrefs.FAN_POWER_ENABLED, false)
}

fun saveFanPowerEnabledStorage(context: Context, enabled: Boolean) {
    context
        .getSharedPreferences(AppPrefs.PREFS_NAME, Context.MODE_PRIVATE)
        .edit()
        .putBoolean(AppPrefs.FAN_POWER_ENABLED, enabled)
        .apply()
}

private const val LAST_FAN_LEVEL = "last_fan_level"

/** The level last set by hand, 1 to 5: what the fan runs at when it is only told to be on. */
fun lastFanLevelStorage(context: Context): Int {
    val saved = context.getSharedPreferences(AppPrefs.PREFS_NAME, Context.MODE_PRIVATE).getInt(LAST_FAN_LEVEL, 0)
    return saved.takeIf { it in 1..5 } ?: QuickControls.observedFanLevel(context)?.takeIf { it > 0 } ?: 3
}

fun saveLastFanLevelStorage(context: Context, level: Int) {
    if (level !in 1..5) return
    context.getSharedPreferences(AppPrefs.PREFS_NAME, Context.MODE_PRIVATE)
        .edit().putInt(LAST_FAN_LEVEL, level).apply()
}
