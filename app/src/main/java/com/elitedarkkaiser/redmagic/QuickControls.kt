package com.elitedarkkaiser.redmagic

import android.content.Context
import com.elitedarkkaiser.redmagic.parts.CoolingOverrides
import com.elitedarkkaiser.redmagic.parts.PartsPrefs
import com.elitedarkkaiser.redmagic.parts.PartsRuntime
import com.elitedarkkaiser.redmagic.parts.PerformanceProfile
import com.elitedarkkaiser.redmagic.parts.SeparationMode
import com.elitedarkkaiser.redmagic.ui.Icons

/**
 * What can be set from the app's notification: the fan, the performance mode, the lights and
 * charge separation. Which of them it carries, and what a tap on one of them does. The
 * notification itself is [AppNotice].
 *
 * Each control is the one the app's own page has, saved to the same place and applied the same
 * way, so the two cannot disagree for longer than it takes one of them to be redrawn.
 */
internal object QuickControls {

    /** One of the settings the notification can carry. */
    enum class Group(val key: String, val title: String, val glyph: String) {
        PERFORMANCE("performance", "Performance mode", Icons.PERF),
        FAN("fan", "Fan", Icons.FAN),
        CHARGE("charge", "Charge separation", Icons.CHARGING),
        LIGHTS("lights", "Lights", Icons.LED);

        companion object {
            fun of(key: String?): Group? = entries.firstOrNull { it.key == key }
        }
    }

    const val ACTION_SET = "com.elitedarkkaiser.redmagic.quick.SET"
    const val ACTION_DISMISSED = "com.elitedarkkaiser.redmagic.quick.DISMISSED"
    const val EXTRA_GROUP = "group"
    const val EXTRA_VALUE = "value"

    /** What the fan can be set to, besides a level from "1" to "5". */
    const val FAN_OFF = "off"
    const val FAN_AUTO = "auto"

    /** What the lights can be set to: every one of them, or a light's name from [lightValue]. */
    const val LIGHTS_ON = "all:on"
    const val LIGHTS_OFF = "all:off"

    private const val PREFS = "quick_controls"
    private const val ENABLED = "enabled"
    private const val DISMISSED = "dismissed"
    private const val FAN_LEVEL = "fan_level"
    private const val SHOWN = "show_"

    /**
     * Told after a change made from the notification has been applied, on the thread that applied
     * it. The app's screens hold some of this in memory and have to be told to read it again.
     */
    @Volatile var onApplied: (() -> Unit)? = null

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Whether the notification stays up with none of the app's features running. */
    fun enabled(c: Context): Boolean = prefs(c).getBoolean(ENABLED, false)

    fun setEnabled(c: Context, on: Boolean) {
        prefs(c).edit().putBoolean(ENABLED, on).apply()
        AppNotice.sync(c)
    }

    /** Whether the notification carries [group]. It has them all until one is switched off. */
    fun shown(c: Context, group: Group): Boolean = prefs(c).getBoolean(SHOWN + group.key, true)

    fun setShown(c: Context, group: Group, on: Boolean) {
        prefs(c).edit().putBoolean(SHOWN + group.key, on).apply()
        AppNotice.refresh(c)
    }

    /** Whether the notification was swiped away, which lasts until something brings it back. */
    fun dismissed(c: Context): Boolean = prefs(c).getBoolean(DISMISSED, false)

    fun setDismissed(c: Context, on: Boolean) {
        if (dismissed(c) != on) prefs(c).edit().putBoolean(DISMISSED, on).apply()
    }

    /**
     * The level the app has just read from the fan. Kept because a level set by hand is saved
     * nowhere else: the Fan page reads it back from the fan each time.
     */
    fun onFanObserved(c: Context, level: Int) {
        val seen = level.coerceIn(0, 5)
        val p = prefs(c)
        if (p.getInt(FAN_LEVEL, -1) == seen) return
        p.edit().putInt(FAN_LEVEL, seen).apply()
        AppNotice.refresh(c)
    }

    /** That level, or null when none has been read yet. */
    fun observedFanLevel(c: Context): Int? = prefs(c).getInt(FAN_LEVEL, -1).takeIf { it in 0..5 }

    /** What the fan is set to: [FAN_OFF], [FAN_AUTO] or a level from "1" to "5". */
    fun fan(c: Context): String = when {
        !isFanPowerEnabledStorage(c) -> FAN_OFF
        isAutoFanEnabledStorage(c) -> FAN_AUTO
        // Switched on and standing still is a place the app's own control can be left. Here it is
        // shown as what it amounts to.
        else -> prefs(c).getInt(FAN_LEVEL, 0).coerceIn(0, 5).let { if (it == 0) FAN_OFF else it.toString() }
    }

    /** The value that switches [light] [on]. */
    fun lightValue(light: NormalLights.Light, on: Boolean): String = "${light.name}:${if (on) "on" else "off"}"

    /**
     * Everything [group] can be set to. A value's place here tells its tap apart from the others:
     * two intents that differ only in their extras are one and the same to the system.
     */
    fun values(group: Group): List<String> = when (group) {
        Group.PERFORMANCE -> PerformanceProfile.entries.map { it.key }
        Group.FAN -> listOf(FAN_OFF, FAN_AUTO) + (1..5).map { it.toString() }
        Group.CHARGE -> SeparationMode.entries.map { it.key }
        Group.LIGHTS -> listOf(LIGHTS_OFF, LIGHTS_ON) +
            NormalLights.Light.entries.flatMap { listOf(lightValue(it, false), lightValue(it, true)) }
    }

    /**
     * Sets [groupKey] to [value], as a tap on the notification asks. Blocking, since the fan and the
     * lights are reached through a root shell: call it off the main thread. Returns why not, if it
     * could not.
     */
    fun set(c: Context, groupKey: String?, value: String?): String? {
        val app = c.applicationContext
        val group = Group.of(groupKey) ?: return null
        if (value == null || value !in values(group)) return null
        val why = runCatching {
            when (group) {
                Group.PERFORMANCE -> setPart(app, PartsPrefs.PROFILE, value)
                Group.CHARGE -> setPart(app, PartsPrefs.SEPARATION, value)
                Group.FAN -> setFan(app, value)
                Group.LIGHTS -> setLights(app, value)
            }
        }.getOrElse { "Couldn't apply that. ${it.message.orEmpty()}".trim() }
        // Kept, and in force once nothing holds the fan any higher. Until then a tap changes nothing.
        val floor = CoolingOverrides.floor
        val asked = if (value == FAN_AUTO) floor else value.toIntOrNull() ?: 0
        AppNotice.answered(app, why ?: when {
            group != Group.FAN || asked >= floor -> null
            asked == 0 -> "Automatic cooling is keeping the fan on"
            else -> "Automatic cooling holds level $floor"
        })
        runCatching { onApplied?.invoke() }
        return why
    }

    /**
     * One of the settings the device controls service looks after. Saved the way the app's own
     * page saves it, and the service is told. Returns why not, if it could not be applied.
     */
    private fun setPart(c: Context, key: String, value: String): String? {
        val prefs = PartsPrefs.prefs(c)
        val before = prefs.getString(key, null)
        prefs.edit().putString(key, value).apply()
        if (PartsRuntime.sync(c)) return null
        // Put back. Nothing was applied, and left as it is the app would name a mode that is not
        // the one in force.
        val why = PartsRuntime.status
        prefs.edit().apply { if (before == null) remove(key) else putString(key, before) }.apply()
        PartsRuntime.sync(c)
        return why
    }

    /**
     * The fan: off, left to the automatic curve, or held at a level. What the Cooling page's
     * controls do between them, in the order they do it. Returns why not, if the fan
     * could not be reached.
     */
    @Synchronized private fun setFan(c: Context, value: String): String? {
        val level = value.toIntOrNull()
        val wasAuto = isAutoFanEnabledStorage(c)
        // The same as a tap on the app's own switch: a choice made here is not to be undone by
        // the first-install reset if that is still waiting for root.
        FreshInstallDefaults.keepUserChoice(c, "fan")

        if (value == FAN_AUTO) {
            if (!HardwareController.enableFan(true)) return FAN_UNREACHABLE
            saveFanPowerEnabledStorage(c, true)
            saveAutoFanEnabledStorage(c, true)
            return runCatching { HardwareServiceActions.startAutoFan(c) }.fold(
                onSuccess = { null },
                onFailure = {
                    saveAutoFanEnabledStorage(c, false)
                    "Couldn't start automatic fan control. Open the app and switch it on there."
                }
            )
        }

        // The automatic curve first: left running, its next pass would set the fan back.
        HardwareServiceActions.stopAutoFan(c)
        val ok = if (level == null) HardwareController.enableFan(false) else HardwareController.setFanLevel(level)
        if (!ok) {
            if (wasAuto) runCatching { HardwareServiceActions.startAutoFan(c) }
            return FAN_UNREACHABLE
        }
        saveAutoFanEnabledStorage(c, false)
        saveFanPowerEnabledStorage(c, level != null)
        prefs(c).edit().putInt(FAN_LEVEL, level ?: 0).apply()
        if (level != null) saveLastFanLevelStorage(c, level)
        // What a call that has stopped the fan puts back is what was picked last.
        if (CallLightingState.fanPaused(c)) CallLightingState.replacePreCallFanState(c, level != null, level ?: 0)
        return null
    }

    /**
     * One light, or all of them, as their own pages switch them. While a game, a call or charging
     * has the lights this only saves, and they follow once they are given back.
     */
    @Synchronized private fun setLights(c: Context, value: String): String? {
        val on = value.endsWith(":on")
        val light = NormalLights.Light.entries.firstOrNull { it.name == value.substringBefore(':') }
        if (light == null) NormalLights.switchAll(c, on) else NormalLights.switch(c, light, on)
        val ok = !LedOwnership.canNormalApply(c) || !HardwareScreenPolicy.isScreenInteractive(c) ||
            if (light == null) NormalLights.write(c) else NormalLights.write(c, light)
        val fan = NormalLights.saved(c, NormalLights.Light.FAN)
        val rotates = light != NormalLights.Light.LOGO && light != NormalLights.Light.TRIGGERS &&
            fan.enabled && fan.color == FanLedCycle.CYCLE_COLOR
        when {
            !NormalLights.wanted(c) -> HardwareServiceActions.stopFanLed(c)
            // It keeps them on, and runs the colour rotation. Told again it writes all three, which
            // has the ones that were not touched start their pattern over.
            rotates || !FanLedService.running -> HardwareServiceActions.startFanLed(c)
        }
        return if (ok) null else "Couldn't reach the lights. Check root access."
    }

    private const val FAN_UNREACHABLE = "Couldn't reach the fan. Check root access."
}
