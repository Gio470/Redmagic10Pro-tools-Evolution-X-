package com.elitedarkkaiser.redmagic

import android.content.Context

/** Saved state for GMS Optimizer. Legacy removed-mod flags are no longer read. */
object PerfTweaksPrefs {
    private const val PREFS = "perf_tweaks"

    const val KEY_GMS_OPTIMIZER = "gms_optimizer_enabled"

    /** The boot the optimizer was last applied in full in, by Android's own count of boots. */
    private const val KEY_GMS_APPLIED_BOOT = "gms_optimizer_applied_boot"

    /** When its restrictions were last applied or put back, in wall-clock milliseconds. */
    private const val KEY_GMS_RENEWED_AT = "gms_optimizer_renewed_at"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun getBoolean(context: Context, key: String): Boolean =
        prefs(context).getBoolean(key, false)

    fun setBoolean(context: Context, key: String, value: Boolean) {
        prefs(context).edit().putBoolean(key, value).apply()
    }

    /** -1 until it has been applied at all, which is no boot's number. */
    fun gmsAppliedBoot(context: Context): Int = prefs(context).getInt(KEY_GMS_APPLIED_BOOT, -1)

    /** 0 until it has been applied at all. */
    fun gmsRenewedAt(context: Context): Long = prefs(context).getLong(KEY_GMS_RENEWED_AT, 0L)

    /** The optimizer was applied in full, in boot number [boot]. */
    fun markGmsApplied(context: Context, boot: Int) {
        prefs(context).edit()
            .putInt(KEY_GMS_APPLIED_BOOT, boot)
            .putLong(KEY_GMS_RENEWED_AT, System.currentTimeMillis())
            .apply()
    }

    /** The restrictions that wear off were put back. */
    fun markGmsRenewed(context: Context) {
        prefs(context).edit().putLong(KEY_GMS_RENEWED_AT, System.currentTimeMillis()).apply()
    }

}
