package com.elitedarkkaiser.redmagic

import android.content.Context
import android.content.SharedPreferences
import com.elitedarkkaiser.redmagic.crosshair.Crosshair
import com.elitedarkkaiser.redmagic.parts.PartsPrefs
import com.elitedarkkaiser.redmagic.storage.AppPrefs
import com.elitedarkkaiser.redmagic.xposed.SoftwareControlsSettings
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.security.MessageDigest

/**
 * The app's settings as one file, and back.
 *
 * What is saved is what the user chose, and not what the app keeps for itself: who has the lights
 * right now, what the fan was doing before a call, what this phone is. Put back on another day, or
 * on another phone, those would have the app act on something that is not so.
 */
object SettingsBackup {
    /** Raised when a file could no longer be read by the version before. */
    private const val FORMAT = 1
    private const val APP = "Redmagic Tools"
    /** Far more than the settings come to, and little enough to read into memory. */
    const val MAX_BYTES = 4 * 1024 * 1024

    /** A preference file, and the keys in it that stay on this phone. */
    private class Part(val name: String, vararg skip: String) { val skip = skip.toSet() }

    private const val FAN_ON = AppPrefs.FAN_POWER_ENABLED
    private const val FAN_AUTO = AppPrefs.AUTO_FAN_ENABLED
    private const val GMS_ON = PerfTweaksPrefs.KEY_GMS_OPTIMIZER
    /** Only in backups. In the app the triggers are on while their service runs. */
    private const val TRIGGERS_ON = "running"

    private val parts = listOf(
        Part(AppPrefs.PREFS_NAME,
            CallLightingState.ACTIVE_KEY, CallLightingState.FAN_PAUSED_KEY, CallLightingState.PRE_CALL_FAN_ENABLED_KEY,
            CallLightingState.PRE_CALL_FAN_LEVEL_KEY, ChargingLedState.ACTIVE_KEY,
            "device_scan_model", "device_scan_market_name", "device_scan_is_10_pro",
            UninstallCleanup.ENABLED),
        Part(PartsPrefs.NAME, "fan_override_active", "fan_override_base", "cleanup_pending", PartsPrefs.SUSPENDED),
        Part("native_tgk_profiles", "runtime_owned", "editor_status"),
        Part("triggers"),
        Part(Crosshair.NAME),
        Part("quick_controls", "dismissed", "fan_level"),
        Part("appearance"),
        Part("glass"),
        Part("sounds"),
        Part("haptics"),
        Part("window_mods"),
        Part("gameassist_mods"),
        Part(SoftwareControlsSettings.PREFS),
        Part("perf_tweaks", "gms_optimizer_applied_boot", "gms_optimizer_renewed_at")
    )

    /**
     * Settings that say what the phone is doing, which only count once the phone has done it. They
     * are read from a backup but left to [SettingsApply] to set.
     */
    private val applied = setOf(AppPrefs.PREFS_NAME to FAN_ON, AppPrefs.PREFS_NAME to FAN_AUTO,
        "perf_tweaks" to GMS_ON, "triggers" to TRIGGERS_ON)

    /** Why a file could not be used, in words for the user. */
    class Unusable(message: String) : Exception(message)

    class Contents internal constructor(
        val version: String,
        val model: String,
        val savedAt: Long,
        internal val values: Map<String, Map<String, Any>>
    ) {
        internal fun flag(file: String, key: String) = values[file]?.get(key) == true
        val fanOn: Boolean get() = flag(AppPrefs.PREFS_NAME, FAN_ON)
        val fanAutomatic: Boolean get() = flag(AppPrefs.PREFS_NAME, FAN_AUTO)
        val triggersOn: Boolean get() = flag("triggers", TRIGGERS_ON)
        val gmsOptimizer: Boolean get() = flag("perf_tweaks", GMS_ON)
    }

    private fun prefs(context: Context, name: String): SharedPreferences =
        context.getSharedPreferences(name, Context.MODE_PRIVATE)

    // ---- Saving -------------------------------------------------------------------------------

    fun write(context: Context): String {
        val settings = JSONObject()
        val values = parts.associate { part ->
            part.name to prefs(context, part.name).all
                .filter { (key, value) -> key !in part.skip && value != null }
                .mapValues { it.value!! }
        }.let { it + ("triggers" to it.getValue("triggers") + (TRIGGERS_ON to HardwareServiceActions.triggersWanted(context))) }
        values.forEach { (name, entries) ->
            settings.put(name, JSONObject().apply {
                entries.toSortedMap().forEach { (key, value) -> encode(value)?.let { put(key, it) } }
            })
        }
        return JSONObject()
            .put("app", APP).put("format", FORMAT).put("version", BuildConfig.VERSION_NAME)
            .put("model", android.os.Build.MODEL).put("saved", System.currentTimeMillis())
            .put("settings", settings).put("check", check(values))
            .toString(1)
    }

    /** Each with its type, which a number read back would otherwise have lost. */
    private fun encode(value: Any): JSONObject? = when (value) {
        is Boolean -> "bool" to value.toString()
        is Int -> "int" to value.toString()
        is Long -> "long" to value.toString()
        is Float -> "float" to value.toString()
        is String -> "text" to value
        is Set<*> -> "list" to JSONArray(value.filterIsInstance<String>().sorted())
        else -> null
    }?.let { (type, text) -> JSONObject().put(type, text) }

    private fun decode(entry: JSONObject): Any {
        val type = entry.keys().next()
        return when (type) {
            "bool" -> entry.getString(type).toBooleanStrict()
            "int" -> entry.getString(type).toInt()
            "long" -> entry.getString(type).toLong()
            "float" -> entry.getString(type).toFloat().also { require(it.isFinite()) }
            "text" -> entry.getString(type)
            "list" -> entry.getJSONArray(type).let { list -> (0 until list.length()).mapTo(HashSet()) { list.getString(it) } }
            else -> throw JSONException(type)
        }
    }

    /** Tells a file that has been cut short or edited from one that is as it was saved. */
    private fun check(values: Map<String, Map<String, Any>>): String {
        val digest = MessageDigest.getInstance("SHA-256")
        values.toSortedMap().forEach { (name, entries) ->
            entries.toSortedMap().forEach { (key, value) ->
                val text = if (value is Set<*>) value.map { it.toString() }.sorted().joinToString("\u0001") else value.toString()
                digest.update("$name\u0000$key\u0000${value.javaClass.simpleName.takeIf { value !is Set<*> }}\u0000$text\u0000".toByteArray())
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    // ---- Reading ------------------------------------------------------------------------------

    /** Reads [text] without changing anything. Throws [Unusable] if it is no backup of this app's. */
    fun read(text: String): Contents {
        val root = runCatching { JSONObject(text) }.getOrNull()
        if (root == null || root.optString("app") != APP) throw Unusable("That isn't a Redmagic Tools backup.")
        if (root.optInt("format") > FORMAT) throw Unusable("That backup is from a newer version of the app.")
        val values = runCatching {
            val settings = root.getJSONObject("settings")
            settings.keys().asSequence().associateWith { name ->
                val entries = settings.getJSONObject(name)
                entries.keys().asSequence().associateWith { decode(entries.getJSONObject(it)) }
            }
        }.getOrNull()
        if (values == null || root.optString("check") != check(values)) {
            throw Unusable("That backup is damaged or has been edited.")
        }
        return Contents(root.optString("version"), root.optString("model"), root.optLong("saved"), values)
    }

    /**
     * Puts the settings in [contents] in place of the ones here. Only the saved ones: the app and
     * the phone follow once [SettingsApply.apply] has been called.
     */
    fun restore(context: Context, contents: Contents) {
        parts.forEach { part ->
            // From a version that did not have this file yet: as it is.
            val saved = contents.values[part.name] ?: return@forEach
            val prefs = prefs(context, part.name)
            val edit = prefs.edit()
            fun mine(key: String) = key !in part.skip && (part.name to key) !in applied
            prefs.all.keys.filter { mine(it) && it !in saved }.forEach { edit.remove(it) }
            saved.filterKeys(::mine).forEach { (key, value) ->
                when (value) {
                    is Boolean -> edit.putBoolean(key, value)
                    is Int -> edit.putInt(key, value)
                    is Long -> edit.putLong(key, value)
                    is Float -> edit.putFloat(key, value)
                    is String -> edit.putString(key, value)
                    is Set<*> -> edit.putStringSet(key, value.filterIsInstance<String>().toSet())
                }
            }
            // In one go: some of these are listened to, and half of them is not a state to act on.
            edit.commit()
        }
        // Kept on the screen, whatever screen it was saved from.
        val (x, y) = Crosshair.shift(context)
        Crosshair.setShift(context, x, y)
    }
}
