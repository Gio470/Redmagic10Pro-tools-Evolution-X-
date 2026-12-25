package com.elitedarkkaiser.redmagic

import android.content.Context

private const val TRIGGER_PREFS_NAME = "triggers"
private const val LEFT_TRIGGER_KEY = "left_trigger"
private const val RIGHT_TRIGGER_KEY = "right_trigger"
private const val TRIGGERS_AUTO_START_KEY = "triggers_auto_start"

data class TriggerPrefsSnapshot(
    val leftTriggerAction: String,
    val rightTriggerAction: String,
    val triggersAutoStart: Boolean
)

fun readTriggerPrefsSnapshot(context: Context): TriggerPrefsSnapshot {
    val prefs = context.getSharedPreferences(TRIGGER_PREFS_NAME, Context.MODE_PRIVATE)
    return TriggerPrefsSnapshot(
        leftTriggerAction = prefs.getString(LEFT_TRIGGER_KEY, "NONE") ?: "NONE",
        rightTriggerAction = prefs.getString(RIGHT_TRIGGER_KEY, "NONE") ?: "NONE",
        triggersAutoStart = prefs.getBoolean(TRIGGERS_AUTO_START_KEY, false)
    )
}

fun initDefaultTriggerMappingsStorage(context: Context) {
    val prefs = context.getSharedPreferences(TRIGGER_PREFS_NAME, Context.MODE_PRIVATE)
    if (!prefs.contains(LEFT_TRIGGER_KEY)) {
        prefs.edit()
            .putString(LEFT_TRIGGER_KEY, "VOL_DOWN")
            .putString(RIGHT_TRIGGER_KEY, "VOL_UP")
            .apply()
    }
}
