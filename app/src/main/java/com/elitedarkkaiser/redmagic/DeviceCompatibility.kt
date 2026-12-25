package com.elitedarkkaiser.redmagic

/**
 * Whether the running device is specifically a RedMagic 10 Pro. This app's sysfs paths (HardwareController) were
 * only confirmed against the 10 Pro, so "some other NX-family phone" is not the same guarantee.
 */
object DeviceCompatibility {
    /** Internal codename for the RedMagic 10 Pro (see git history: "NX789J Rebrand"). */
    const val REDMAGIC_10_PRO_CODENAME = "NX789J"
    private const val REDMAGIC_10_PRO_MARKET_NAME = "RedMagic 10 Pro"

    /**
     * Whether this is the stock system, by the name of its build or by its launcher, which is part
     * of it and of no other. There the system has its own say in the fan, the lights, the triggers
     * and the Magic Key. A launcher that was removed for its user is still part of the system.
     * Other systems may have the stock build's name inside theirs, so it has to be at the start.
     * The clean-up asks the same in [UninstallCleanup.STOCK_SYSTEM] and in undo.sh.
     */
    fun isRedMagicOs(context: android.content.Context): Boolean =
        android.os.Build.DISPLAY.startsWith("RedMagicOS") || runCatching { context.packageManager.getPackageInfo("com.zte.mifavor.launcher",
            android.content.pm.PackageManager.MATCH_UNINSTALLED_PACKAGES) }.isSuccess

    fun isRedMagic10Pro(model: String, marketName: String): Boolean {
        return model.trim().equals(REDMAGIC_10_PRO_CODENAME, ignoreCase = true) ||
            marketName.trim().contains(REDMAGIC_10_PRO_MARKET_NAME, ignoreCase = true)
    }
}
