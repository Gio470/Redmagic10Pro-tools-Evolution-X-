package com.elitedarkkaiser.redmagic.ui

import android.content.Context
import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.elitedarkkaiser.redmagic.ui.glassbar.isGlassBlurSupported

/**
 * The app's liquid glass: whether it is on, and the numbers it is drawn with, which the Glass
 * playground sets. Everything made of glass reads [on] and [now] as it is drawn, so a change here
 * is on screen with the next frame. Main thread only.
 */
object GlassPrefs {

    /** One set of effect parameters. */
    data class Effects(
        /** Frosting. High values look soft but erase the detail refraction needs to be visible. */
        val blurRadiusDp: Float = 4f,
        /** How far in from the rim the refraction reaches -- the apparent thickness of the glass. */
        val refractionHeightDp: Float = 24f,
        /** How hard the rim bends what is behind it. */
        val refractionAmountDp: Float = 24f,
        /**
         * The colour wash over the material -- how much of [GlassTint]'s wash lands on the pane.
         * Not an opacity directly: [GlassTint.bar] maps it onto the range the bars use.
         */
        val tintAlpha: Float = 0.22f,
        /**
         * Whether that wash is the theme's own colour and not a neutral lifted off the surface.
         * The colour is whatever the app is themed with, so it follows Dynamic Color to the
         * wallpaper, and [tintAlpha] is still how much of it lands: at nothing the glass is as
         * clear as it ever was, and at the top it is a pane of the theme's colour.
         */
        val themedTint: Boolean = false,
        /** Splits the refracted edge into red and blue fringes, like a real lens. */
        val dispersion: Boolean = false,
        /** Shading across the pane, so it reads as a slab rather than a hole. */
        val depthEffect: Boolean = false,
        /** The docked bar's top corners. The floating bar is a capsule and has no say in this. */
        val dockedCornerDp: Float = 22f,
        /** How much of its colour a glass button has. One that is on has a little more. */
        val buttonTint: Float = 0.62f,
        /** The light along the edge of a piece of glass, against how it was designed. */
        val edgeLight: Float = 1f,
        /** How far pieces reach to run together as they split and join, against the same. */
        val melt: Float = 1f,
        /** How much of its own size a pressed piece gains. */
        val pressGrowth: Float = 0.12f,
        /** The floating trigger menu: the blur behind it, and how much of its colour it has. */
        val menuBlurDp: Float = 22f,
        val menuTint: Float = 0.72f,
        /** How much colour L and R have at their edge. Their middle has half of it. */
        val markerTint: Float = 0.84f
    )

    /** Default material, also used by Reset. Dynamic tint is on: the glass takes the theme's colour. */
    val DEFAULT = Effects(depthEffect = true, themedTint = true)

    /** Slider ranges, kept here so the playground and any future editor agree on them. */
    const val MAX_BLUR_DP = 24f
    const val MAX_REFRACTION_HEIGHT_DP = 48f
    const val MAX_REFRACTION_AMOUNT_DP = 64f
    const val MAX_TINT = 0.6f
    const val MAX_DOCKED_CORNER_DP = 40f
    const val MAX_EDGE_LIGHT = 2f
    const val MAX_MELT = 2f
    const val MAX_PRESS_GROWTH = 0.24f
    const val MAX_MENU_BLUR_DP = 40f

    private const val PREFS = "glass"
    private const val KEY_BLUR = "blur_dp"
    private const val KEY_REFRACTION_HEIGHT = "refraction_height_dp"
    private const val KEY_REFRACTION_AMOUNT = "refraction_amount_dp"
    private const val KEY_TINT = "tint_alpha"
    private const val KEY_THEMED_TINT = "tint_themed"
    private const val KEY_DISPERSION = "dispersion"
    private const val KEY_DEPTH = "depth_effect"
    private const val KEY_DOCKED_CORNER = "docked_corner_dp"
    private const val KEY_BUTTON_TINT = "button_tint"
    private const val KEY_EDGE_LIGHT = "edge_light"
    private const val KEY_MELT = "melt"
    private const val KEY_PRESS_GROWTH = "press_growth"
    private const val KEY_MENU_BLUR = "menu_blur_dp"
    private const val KEY_MENU_TINT = "menu_tint"
    private const val KEY_MARKER_TINT = "marker_tint"

    /** Liquid glass is turned on, on a phone that can draw it. */
    var on by mutableStateOf(false)
        private set

    /** What it is drawn with now. */
    var now by mutableStateOf(DEFAULT)
        private set

    /**
     * How much of its colour a button has, off and on. Without glass there is nothing to see through.
     * One that is on keeps most of it, since what is written on it is coloured for that.
     */
    val offTint: Float get() = if (on) now.buttonTint else 1f
    val onTint: Float get() = if (on) (now.buttonTint + 0.2f).coerceIn(0.8f, 1f) else 1f

    private val followers = LinkedHashSet<() -> Unit>()
    private var version = 0

    /** Reads what is saved. Once, as the app's process starts. */
    fun load(context: Context) {
        on = isGlassBlurSupported() && ThemePrefs.useGlassBlur(context)
        now = effects(context)
    }

    fun setOn(context: Context, value: Boolean) {
        ThemePrefs.setUseGlassBlur(context, value)
        on = isGlassBlurSupported() && value
        tell()
    }

    /**
     * For a View, which cannot watch [on] and [now] the way Compose does: calls [change] when
     * either changes, for as long as [view] is on screen, and as it comes back if one did meanwhile.
     */
    fun follow(view: View, change: () -> Unit) {
        var seen = version
        val follower = { seen = version; change() }
        val attach = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                followers += follower
                if (seen != version) follower()
            }
            override fun onViewDetachedFromWindow(v: View) { followers -= follower }
        }
        view.addOnAttachStateChangeListener(attach)
        if (view.isAttachedToWindow) followers += follower
    }

    private fun tell() {
        version++
        followers.toList().forEach { it() }
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun effects(context: Context): Effects {
        val p = prefs(context)
        return Effects(
            blurRadiusDp = p.getFloat(KEY_BLUR, DEFAULT.blurRadiusDp),
            refractionHeightDp = p.getFloat(KEY_REFRACTION_HEIGHT, DEFAULT.refractionHeightDp),
            refractionAmountDp = p.getFloat(KEY_REFRACTION_AMOUNT, DEFAULT.refractionAmountDp),
            tintAlpha = p.getFloat(KEY_TINT, DEFAULT.tintAlpha),
            themedTint = p.getBoolean(KEY_THEMED_TINT, DEFAULT.themedTint),
            dispersion = p.getBoolean(KEY_DISPERSION, DEFAULT.dispersion),
            depthEffect = p.getBoolean(KEY_DEPTH, DEFAULT.depthEffect),
            dockedCornerDp = p.getFloat(KEY_DOCKED_CORNER, DEFAULT.dockedCornerDp),
            buttonTint = p.getFloat(KEY_BUTTON_TINT, DEFAULT.buttonTint),
            edgeLight = p.getFloat(KEY_EDGE_LIGHT, DEFAULT.edgeLight),
            melt = p.getFloat(KEY_MELT, DEFAULT.melt),
            pressGrowth = p.getFloat(KEY_PRESS_GROWTH, DEFAULT.pressGrowth),
            menuBlurDp = p.getFloat(KEY_MENU_BLUR, DEFAULT.menuBlurDp),
            menuTint = p.getFloat(KEY_MENU_TINT, DEFAULT.menuTint),
            markerTint = p.getFloat(KEY_MARKER_TINT, DEFAULT.markerTint)
        )
    }

    fun setEffects(context: Context, effects: Effects) {
        prefs(context).edit()
            .putFloat(KEY_BLUR, effects.blurRadiusDp)
            .putFloat(KEY_REFRACTION_HEIGHT, effects.refractionHeightDp)
            .putFloat(KEY_REFRACTION_AMOUNT, effects.refractionAmountDp)
            .putFloat(KEY_TINT, effects.tintAlpha)
            .putBoolean(KEY_THEMED_TINT, effects.themedTint)
            .putBoolean(KEY_DISPERSION, effects.dispersion)
            .putBoolean(KEY_DEPTH, effects.depthEffect)
            .putFloat(KEY_DOCKED_CORNER, effects.dockedCornerDp)
            .putFloat(KEY_BUTTON_TINT, effects.buttonTint)
            .putFloat(KEY_EDGE_LIGHT, effects.edgeLight)
            .putFloat(KEY_MELT, effects.melt)
            .putFloat(KEY_PRESS_GROWTH, effects.pressGrowth)
            .putFloat(KEY_MENU_BLUR, effects.menuBlurDp)
            .putFloat(KEY_MENU_TINT, effects.menuTint)
            .putFloat(KEY_MARKER_TINT, effects.markerTint)
            .apply()
        now = effects
        tell()
    }
}
