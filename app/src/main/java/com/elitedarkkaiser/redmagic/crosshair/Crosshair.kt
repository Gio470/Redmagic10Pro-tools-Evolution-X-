package com.elitedarkkaiser.redmagic.crosshair

import android.content.Context
import android.os.Process
import android.provider.Settings
import com.elitedarkkaiser.redmagic.LedColor
import com.elitedarkkaiser.redmagic.PermissionActions
import com.elitedarkkaiser.redmagic.RootShell
import com.elitedarkkaiser.redmagic.getSavedGamePackagesStorage
import com.elitedarkkaiser.redmagic.hasCachedRootAccessStorage
import com.elitedarkkaiser.redmagic.parts.PartsPolicy

/** What the crosshair looks like. The colour is a [LedColor] id, as the lights' colours are. */
internal data class CrosshairLook(
    val style: CrosshairStyle,
    val color: Int,
    val sizeDp: Int,
    val thicknessDp: Int,
    val opacity: Int,
    val outline: Boolean
) {
    val rgb: Int get() = LedColor.rgb(color) ?: 0xFFFFFF
}

/** The crosshair's settings, and what it needs from Android before it can be shown. */
internal object Crosshair {
    const val NAME = "crosshair"
    val WHITE = LedColor.custom(0xFFFFFF)
    private const val GREEN = 5

    /**
     * How solid it may get. From Android 12 a touch that lands on another app's window more solid
     * than this never reaches the game under it.
     */
    const val MAX_OPACITY = 80
    const val MIN_OPACITY = 20
    val SIZES = 12..80
    val THICKNESSES = 1..6

    /** How far from the middle it can be moved. */
    const val MAX_SHIFT_DP = 80

    private const val ENABLED = "enabled"
    private const val EVERYWHERE = "everywhere"
    private const val STYLE = "style"
    private const val COLOR = "color"
    private const val SIZE = "size"
    private const val THICKNESS = "thickness"
    private const val OPACITY = "opacity"
    private const val OUTLINE = "outline"
    private const val SHIFT_X = "shift_x"
    private const val SHIFT_Y = "shift_y"
    private const val BUTTON = "quick_hide"
    private const val BUTTON_X = "quick_hide_x"
    private const val BUTTON_Y = "quick_hide_y"

    fun prefs(context: Context) = context.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun enabled(context: Context) = prefs(context).getBoolean(ENABLED, false)
    fun setEnabled(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(ENABLED, on).apply()
        CrosshairService.sync(context)
    }

    /** Over any app, rather than only the chosen games. */
    fun everywhere(context: Context) = prefs(context).getBoolean(EVERYWHERE, false)
    fun setEverywhere(context: Context, on: Boolean) = prefs(context).edit().putBoolean(EVERYWHERE, on).apply()

    fun look(context: Context): CrosshairLook = prefs(context).let { p ->
        CrosshairLook(
            style = CrosshairStyle.entries.firstOrNull { it.key == p.getString(STYLE, null) } ?: CrosshairStyle.OPEN,
            color = p.getInt(COLOR, GREEN),
            sizeDp = p.getInt(SIZE, 28).coerceIn(SIZES),
            thicknessDp = p.getInt(THICKNESS, 2).coerceIn(THICKNESSES),
            opacity = p.getInt(OPACITY, MAX_OPACITY).coerceIn(MIN_OPACITY, MAX_OPACITY),
            outline = p.getBoolean(OUTLINE, true)
        )
    }

    fun setLook(context: Context, look: CrosshairLook) = prefs(context).edit()
        .putString(STYLE, look.style.key).putInt(COLOR, look.color).putInt(SIZE, look.sizeDp)
        .putInt(THICKNESS, look.thicknessDp).putInt(OPACITY, look.opacity).putBoolean(OUTLINE, look.outline)
        .apply()

    /** Pixels right of and below the middle of the screen, whichever way up it is. */
    fun shift(context: Context): Pair<Int, Int> =
        prefs(context).let { it.getInt(SHIFT_X, 0) to it.getInt(SHIFT_Y, 0) }

    fun setShift(context: Context, x: Int, y: Int) {
        val most = (MAX_SHIFT_DP * context.resources.displayMetrics.density).toInt()
        prefs(context).edit().putInt(SHIFT_X, x.coerceIn(-most, most)).putInt(SHIFT_Y, y.coerceIn(-most, most)).apply()
    }

    fun button(context: Context) = prefs(context).getBoolean(BUTTON, false)
    fun setButton(context: Context, on: Boolean) = prefs(context).edit().putBoolean(BUTTON, on).apply()

    /** Where the button is, as parts of the room it has across and down the screen. */
    fun buttonAt(context: Context): Pair<Float, Float> =
        prefs(context).let { it.getFloat(BUTTON_X, 1f) to it.getFloat(BUTTON_Y, 0.3f) }

    fun setButtonAt(context: Context, x: Float, y: Float) = prefs(context).edit()
        .putFloat(BUTTON_X, x.coerceIn(0f, 1f)).putFloat(BUTTON_Y, y.coerceIn(0f, 1f)).apply()

    /** The games picked in the app, and Game Space's own where the phone has it. */
    fun games(context: Context): Set<String> = getSavedGamePackagesStorage(context) +
        PartsPolicy.games(runCatching {
            Settings.System.getString(context.contentResolver, "gamespace_game_list")
        }.getOrNull())

    fun hasAccess(context: Context): Boolean = Settings.canDrawOverlays(context) &&
        (everywhere(context) || PermissionActions.hasUsageStatsPermission(context))

    /** Gives the app what is missing through root, then calls [done] on the main thread. */
    fun ensureAccess(context: Context, done: () -> Unit) {
        val app = context.applicationContext
        if (hasAccess(app)) { done(); return }
        Thread({
            if (hasCachedRootAccessStorage(app)) {
                val user = Process.myUid() / 100_000
                RootShell.exec("cmd appops set --user $user ${app.packageName} SYSTEM_ALERT_WINDOW allow; " +
                    "cmd appops set --user $user ${app.packageName} GET_USAGE_STATS allow")
            }
            app.mainExecutor.execute {
                CrosshairService.refresh()
                done()
            }
        }, "crosshair-access").start()
    }
}
