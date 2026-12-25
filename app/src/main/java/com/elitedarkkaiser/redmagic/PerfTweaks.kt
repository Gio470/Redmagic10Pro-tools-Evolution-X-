package com.elitedarkkaiser.redmagic

import android.content.Context
import android.provider.Settings

/** Root implementations of Cache Cleaner and GMS Optimizer. Call off the main thread. */
object PerfTweaks {

    // ---- Cache Cleaner ------------------------------------------------------------------------

    /** One stage of a clean: what the card says while it runs, and the commands it is. */
    private class CleanStep(val label: String, val script: String)

    /**
     * The clean, in the order it runs: fstrim every partition, clear every app's cache and
     * code_cache, and the handful of `cmd` resets the original's action.sh ran. Ordinary
     * maintenance -- the same kind of thing Android's own JobScheduler does on a cadence, just run
     * on demand. Cut into stages so that the card can say which one it is on: the trims and the
     * deletes are the slow ones, and each is a stage of its own.
     */
    private val cleanSteps = listOf(
        CleanStep(
            "Trimming system storage",
            "for p in system vendor cache metadata odm system_ext product; do fstrim -v \"/\$p\"; done"
        ),
        CleanStep("Trimming app storage", "fstrim -v /data"),
        CleanStep(
            "Clearing app caches",
            "find /data/data/*/cache/* -delete\nfind /data/user_de/*/*/cache/* -delete"
        ),
        CleanStep(
            "Clearing code caches",
            "find /data/data/*/code_cache/* -delete\nfind /data/user_de/*/*/code_cache/* -delete"
        ),
        CleanStep("Clearing caches on shared storage", "find /sdcard/Android/data/*/cache/* -delete"),
        CleanStep("Asking Android to trim its caches", "pm trim-caches 1024G"),
        CleanStep(
            "Resetting system statistics",
            listOf(
                "cmd stats clear-puller-cache",
                "cmd activity clear-debug-app",
                "cmd activity clear-watch-heap -a",
                "cmd activity clear-exit-info",
                "cmd content reset-today-stats",
                "cmd blob_store clear-all-blobs",
                "cmd blob_store clear-all-sessions",
                "dumpsys procstats --clear"
            ).joinToString("\n")
        ),
        CleanStep("Cleaning up compiled app code", "cmd package art cleanup"),
        CleanStep("Writing changes to storage", "sync")
    )

    /** How many stages a clean has, for a caller that shows one before the first is reported. */
    val cleanStepCount: Int get() = cleanSteps.size

    private const val STEP_MARK = "@@step "
    private const val DONE_MARK = "@@done"

    /**
     * Runs the clean in one root shell, calling [onStep] as each stage starts with its place in
     * the run and what it is. True if the shell got to the end of it; false if it never started,
     * which is root being refused, or stopped part way.
     *
     * [onStep] is called on this thread, the one the clean is running on.
     */
    fun cleanCache(onStep: (index: Int, total: Int, label: String) -> Unit): Boolean {
        val script = buildString {
            cleanSteps.forEachIndexed { index, step ->
                append("echo '").append(STEP_MARK).append(index).append("'\n")
                // What the commands print stays out of the stream the marks are read from.
                append("{\n").append(step.script).append("\n} >/dev/null 2>&1\n")
            }
            append("echo '").append(DONE_MARK).append("'\n")
        }
        var finished = false
        RootShell.execStreaming(script) { line ->
            if (line == DONE_MARK) {
                finished = true
            } else if (line.startsWith(STEP_MARK)) {
                val index = line.removePrefix(STEP_MARK).trim().toIntOrNull()
                val step = index?.let { cleanSteps.getOrNull(it) }
                if (index != null && step != null) onStep(index, cleanSteps.size, step.label)
            }
        }
        return finished
    }

    // ---- GMS Optimizer --------------------------------------------------------------------------

    /**
     * One at a time. The switch and [GmsOptimizerKeeper] both run these scripts, each from a
     * thread of its own, and one of them finishing after the other has started would leave the
     * phone in the state the switch was just moved away from.
     */
    private val gmsLock = Any()

    /**
     * Turns the optimizer on or off and remembers which, which is what [GmsOptimizerKeeper] goes
     * by afterwards. False if the root shell refused, and then nothing is remembered: the switch
     * is still where it was.
     *
     * The restrictions are the appops, component and doze/hibernation ones from the original's
     * service.sh, applied to every installed package whose name contains "gms". This is the module
     * that will visibly change how the phone behaves -- background sync, push notifications and
     * Find My Device all lean on the access this switches off -- which is stated in the row's own
     * supporting text, not just here.
     */
    fun setGmsOptimizer(context: Context, on: Boolean): Boolean = synchronized(gmsLock) {
        val app = context.applicationContext
        val ok = runGms(app, on, everything = true)
        if (ok) {
            PerfTweaksPrefs.setBoolean(app, PerfTweaksPrefs.KEY_GMS_OPTIMIZER, on)
            if (on) PerfTweaksPrefs.markGmsApplied(app, bootCount(app))
        }
        ok
    }

    /**
     * Puts the optimizer's restrictions back, if it is switched on. This is what keeps it working:
     * the original was a script that ran at every start of the phone, and applied once from a
     * switch it wears off.
     *
     * Once per boot that is everything, the way the switch applies it, because a restart is where
     * Android goes back to its own lists. Any other time it is only the restrictions Android lets
     * go of by itself as Play Services is used: its standby bucket, its idle flag and its place on
     * the battery and data exemption lists. Those are put back without stopping anything. Play
     * Services is only stopped along with everything else: stopping it is the one part of this
     * that can be felt, by whatever is using it at that moment, so it is done when the switch is
     * turned on and once after a restart, and not every half hour.
     *
     * True if there was nothing to do or it was done; false if the root shell refused.
     */
    fun renewGmsOptimizer(context: Context): Boolean = synchronized(gmsLock) {
        val app = context.applicationContext
        // Read here, with the lock held: the switch may have been turned off while this waited.
        if (!PerfTweaksPrefs.getBoolean(app, PerfTweaksPrefs.KEY_GMS_OPTIMIZER)) return@synchronized true
        val boot = bootCount(app)
        val everything = PerfTweaksPrefs.gmsAppliedBoot(app) != boot
        val ok = runGms(app, on = true, everything = everything)
        if (ok) {
            if (everything) PerfTweaksPrefs.markGmsApplied(app, boot) else PerfTweaksPrefs.markGmsRenewed(app)
        }
        ok
    }

    /** Whether the optimizer has still to be applied in full since the phone last started. */
    fun gmsOptimizerDueInFull(context: Context): Boolean =
        PerfTweaksPrefs.gmsAppliedBoot(context) != bootCount(context)

    /** Android's own count of how many times the phone has started: one number per boot. */
    internal fun bootCount(context: Context): Int =
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)

    /**
     * [everything] is all of it, as the switch applies it. Without, only what [renewGmsOptimizer]
     * describes as wearing off, and nothing that stops a process.
     */
    private fun runGms(context: Context, on: Boolean, everything: Boolean): Boolean {
        // Asked first. Without root the package list below comes back empty, and an empty list
        // is also what a phone with no Play Services gives, which is not a failure.
        if (!RootShell.hasRoot()) return false
        val packages = gmsPackages(context)
        if (packages.isEmpty()) return true

        val script = buildString {
            if (on && everything) {
                // Written down first, for the switch and for an uninstall to go back by. What the
                // settings were can only be read before this has been on.
                append(UninstallCleanup.write(UninstallCleanup.Note.GMS, buildString { appendPackages(packages, on = false, everything = true) }))
                append('\n')
                if (!PerfTweaksPrefs.getBoolean(context, PerfTweaksPrefs.KEY_GMS_OPTIMIZER)) {
                    append(UninstallCleanup.writeSettings(UninstallCleanup.Note.GMS_SETTINGS, gmsSettings.map { it.table to it.key }))
                    append('\n')
                }
            }
            appendPackages(packages, on, everything)
            if (everything) {
                if (on) {
                    gmsSettings.forEach { append("settings put ${it.table} ${it.key} ${it.whenOn}\n") }
                } else {
                    val note = UninstallCleanup.Note.GMS_SETTINGS
                    append("if [ -f ${note.path} ]; then sh ${note.path}; else\n").append(settingsUndo()).append("fi\n")
                    append(UninstallCleanup.forget(note)).append('\n')
                    append(UninstallCleanup.forget(UninstallCleanup.Note.GMS)).append('\n')
                }
            }
            // What the shell reports is whether it ran, not whether the last of these happened to
            // be a command this build of Android has. Several of them are not on every build.
            append("true\n")
        }
        return RootShell.exec(script)
    }

    /** One of the system settings the optimizer changes. [whenOff] of null is taken out again. */
    private class GmsSetting(val table: String, val key: String, val whenOn: String, val whenOff: String?)

    private val gmsSettings = listOf(
        GmsSetting("global", "gms_checkin_timeout_min", "120", null),
        // Holds the name of the assistant app, so there is no value of this app's own to put back.
        GmsSetting("secure", "assistant", "0", null),
        GmsSetting("secure", "smartspace", "0", "1"),
        GmsSetting("global", "google_core_control", "0", "1"),
        GmsSetting("global", "hotword_detection_enabled", "0", "1"),
        GmsSetting("secure", "systemui.google.opa_enabled", "0", "1"),
        GmsSetting("secure", "adaptive_connectivity_enabled", "0", "1")
    )

    /** Commands that put the settings back to their usual values, for where what they were is not known. */
    fun settingsUndo(): String = gmsSettings.joinToString("") {
        if (it.whenOff == null) "settings delete ${it.table} ${it.key}\n"
        else "settings put ${it.table} ${it.key} ${it.whenOff}\n"
    }

    /** Commands that lift the restrictions on each package, or null if there are none. Blocking. */
    fun undoScript(context: Context): String? = gmsPackages(context).takeIf { it.isNotEmpty() }
        ?.let { packages -> buildString { appendPackages(packages, on = false, everything = true) } }

    private fun StringBuilder.appendPackages(packages: List<String>, on: Boolean, everything: Boolean) {
        packages.forEach { gms ->
            if (everything) appendLasting(gms, on)

            if (on) {
                if (everything) append("am force-stop $gms; am kill $gms; am kill-all $gms\n")
                append("dumpsys deviceidle whitelist -$gms\n")
                append("dumpsys deviceidle sys-whitelist -$gms\n")
                // Hibernating a package stops it, so it goes with the stop above.
                if (everything) append("cmd app_hibernation set-state $gms true\n")
                append("am set-inactive --user 0 $gms true\n")
                append("am set-standby-bucket --user 0 $gms restricted\n")
                append("am set-bg-restriction-level --user 0 $gms hibernation\n")
                append("cmd connectivity set-background-networking-enabled-for-uid $gms false\n")
                append("cmd netpolicy remove restrict-background-whitelist $gms\n")
                append("cmd netpolicy add restrict-background-blacklist $gms\n")
                append("cmd netpolicy remove app-idle-whitelist $gms\n")
                append("cmd connectivity set-package-networking-enabled false $gms\n")
            } else {
                append("dumpsys deviceidle whitelist +$gms\n")
                append("dumpsys deviceidle sys-whitelist +$gms\n")
                append("cmd app_hibernation set-state $gms false\n")
                append("am set-inactive --user 0 $gms false\n")
                append("am set-standby-bucket --user 0 $gms active\n")
                append("am set-bg-restriction-level --user 0 $gms none\n")
                append("cmd connectivity set-background-networking-enabled-for-uid $gms true\n")
                append("cmd netpolicy remove restrict-background-blacklist $gms\n")
                append("cmd netpolicy add app-idle-whitelist $gms\n")
                append("cmd connectivity set-package-networking-enabled true $gms\n")
            }
        }
    }

    /**
     * The restrictions Android keeps once they are set: app-op modes and disabled components.
     * Written with everything else, and not again when the rest is renewed.
     */
    private fun StringBuilder.appendLasting(gms: String, on: Boolean) {
        if (on) {
            listOf(
                "ACCESS_RESTRICTED_SETTINGS" to "ignore",
                "ACTIVITY_RECOGNITION" to "deny",
                "ACTIVITY_RECOGNITION_SOURCE" to "deny",
                "ASSIST_STRUCTURE" to "ignore",
                "AUTO_REVOKE_PERMISSIONS_IF_UNUSED" to "ignore",
                "BODY_SENSORS" to "deny",
                "GET_ACCOUNTS" to "deny",
                "GET_USAGE_STATS" to "deny",
                "SCHEDULE_EXACT_ALARM" to "deny",
                "MONITOR_HIGH_POWER_LOCATION" to "deny",
                "MONITOR_LOCATION" to "ignore",
                "RUN_USER_INITIATED_JOBS" to "deny",
                "INTERACT_ACROSS_PROFILES" to "deny",
                "START_FOREGROUND" to "ignore",
                "SYSTEM_EXEMPT_FROM_HIBERNATION" to "deny",
                "SYSTEM_EXEMPT_FROM_POWER_RESTRICTIONS" to "deny",
                "WAKE_LOCK" to "ignore",
                "LOADER_USAGE_STATS" to "deny",
                "READ_WRITE_HEALTH_DATA" to "deny",
                "READ_CALL_LOG" to "deny",
                "WRITE_CALL_LOG" to "deny",
                "QUERY_ALL_PACKAGES" to "deny",
                "RUN_ANY_IN_BACKGROUND" to "ignore",
                "RUN_IN_BACKGROUND" to "ignore",
                "FOREGROUND_SERVICE_SPECIAL_USE" to "ignore",
                "INSTANT_APP_START_FOREGROUND" to "ignore"
            ).forEach { (op, mode) -> append("appops set $gms $op $mode\n") }
        } else {
            // "allow" is every one of the ops above's own default.
            setOf(
                "ACCESS_RESTRICTED_SETTINGS", "ACTIVITY_RECOGNITION", "ACTIVITY_RECOGNITION_SOURCE",
                "ASSIST_STRUCTURE", "AUTO_REVOKE_PERMISSIONS_IF_UNUSED", "BODY_SENSORS",
                "GET_ACCOUNTS", "GET_USAGE_STATS", "SCHEDULE_EXACT_ALARM",
                "MONITOR_HIGH_POWER_LOCATION", "MONITOR_LOCATION", "RUN_USER_INITIATED_JOBS",
                "INTERACT_ACROSS_PROFILES", "START_FOREGROUND", "SYSTEM_EXEMPT_FROM_HIBERNATION",
                "SYSTEM_EXEMPT_FROM_POWER_RESTRICTIONS", "WAKE_LOCK", "LOADER_USAGE_STATS",
                "READ_WRITE_HEALTH_DATA", "READ_CALL_LOG", "WRITE_CALL_LOG", "QUERY_ALL_PACKAGES",
                "RUN_ANY_IN_BACKGROUND", "RUN_IN_BACKGROUND", "FOREGROUND_SERVICE_SPECIAL_USE",
                "INSTANT_APP_START_FOREGROUND"
            ).forEach { op -> append("appops set $gms $op allow\n") }
        }

        if (gms == "com.google.android.gms") {
            val verb = if (on) "disable" else "enable"
            append("pm $verb com.google.android.gms/.auth.managed.admin.DeviceAdminReceiver\n")
            append("pm $verb com.google.android.gms/.mdm.receivers.MdmDeviceAdminReceiver\n")
            append("pm $verb com.google.android.gms/.chimera.GmsIntentOperationService\n")
        }
    }

    /** Every installed package whose name suggests it is part of Google Play Services. */
    private fun gmsPackages(context: Context): List<String> {
        val output = RootShell.execForOutput("cmd package list packages -a") ?: return emptyList()
        return output.lineSequence()
            .mapNotNull { line -> line.substringAfter("package:", "").takeIf { it.isNotBlank() } }
            .filter { it.contains("gms") && !it.contains("revanced") }
            .toList()
            .ifEmpty {
                // The `cmd package` form needs a live activity-manager binder call, which some
                // ROMs refuse from a plain root shell. `pm` is the older, always-available path.
                RootShell.execForOutput("pm list packages")
                    ?.lineSequence()
                    ?.mapNotNull { it.substringAfter("package:", "").takeIf { p -> p.isNotBlank() } }
                    ?.filter { it.contains("gms") && !it.contains("revanced") }
                    ?.toList()
                    .orEmpty()
            }
    }

}
