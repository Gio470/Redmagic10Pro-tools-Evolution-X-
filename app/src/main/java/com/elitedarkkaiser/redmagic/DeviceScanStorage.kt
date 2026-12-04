package com.elitedarkkaiser.redmagic

import android.content.Context
import com.elitedarkkaiser.redmagic.storage.AppPrefs

private const val DEVICE_SCAN_MODEL = "device_scan_model"
private const val DEVICE_SCAN_MARKET_NAME = "device_scan_market_name"
private const val DEVICE_SCAN_IS_10_PRO = "device_scan_is_10_pro"

fun saveDeviceCapabilityReportStorage(context: Context, report: DeviceCapabilityReport) {
    context.getSharedPreferences(AppPrefs.PREFS_NAME, Context.MODE_PRIVATE)
        .edit()
        .putString(DEVICE_SCAN_MODEL, report.model)
        .putString(DEVICE_SCAN_MARKET_NAME, report.marketName)
        .putBoolean(DEVICE_SCAN_IS_10_PRO, report.isRedMagic10Pro)
        .apply()
}

fun isRedMagic10ProStorage(context: Context): Boolean {
    return context.getSharedPreferences(AppPrefs.PREFS_NAME, Context.MODE_PRIVATE)
        .getBoolean(DEVICE_SCAN_IS_10_PRO, false)
}

fun deviceScanModelStorage(context: Context): String {
    val prefs = context.getSharedPreferences(AppPrefs.PREFS_NAME, Context.MODE_PRIVATE)
    val model = prefs.getString(DEVICE_SCAN_MODEL, null)?.trim().orEmpty()
    val marketName = prefs.getString(DEVICE_SCAN_MARKET_NAME, null)?.trim().orEmpty()
    return when {
        model.isBlank() -> "Unknown"
        marketName.isBlank() || marketName.equals(model, ignoreCase = true) -> model
        else -> "$model ($marketName)"
    }
}

fun hasDeviceCapabilityReportStorage(context: Context): Boolean {
    // Was previously reading a different prefs file/key than saveDeviceCapabilityReportStorage
    // ever wrote to, so this always returned false and the background scan re-ran on every
    // launch rather than caching.
    return context.getSharedPreferences(AppPrefs.PREFS_NAME, Context.MODE_PRIVATE)
        .contains(DEVICE_SCAN_MODEL)
}
