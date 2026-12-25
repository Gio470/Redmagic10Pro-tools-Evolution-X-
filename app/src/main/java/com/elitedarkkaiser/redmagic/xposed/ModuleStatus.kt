package com.elitedarkkaiser.redmagic.xposed

/**
 * Whether the Xposed module is actually running, in one place.
 *
 * The tabs with its tweaks on them ask before they let anything that depends on it be switched on.
 *
 * "Running" means the module's hooks reported in on *this* boot -- see [WindowModConfig.KEY_BOOT_ID]
 * for why the report alone is not enough.
 */
object ModuleStatus {

    data class Summary(
        /** Hooks reported in this boot. */
        val loaded: Boolean,
        /** Loaded, and every hook installed. Anything that needs the module needs this. */
        val healthy: Boolean
    )

    /** Blocking: reads a file over root. */
    fun read(): Summary {
        val status = WindowModSettings.readModuleStatus()
        val hooks = status.orEmpty().filterKeys { it.startsWith("hook.") }
        val loaded = status != null && hooks.isNotEmpty()
        return Summary(loaded = loaded, healthy = loaded && hooks.values.all { it == "ok" })
    }
}
