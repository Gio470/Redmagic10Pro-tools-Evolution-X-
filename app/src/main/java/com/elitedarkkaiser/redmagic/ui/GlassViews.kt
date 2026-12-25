package com.elitedarkkaiser.redmagic.ui

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.animation.OvershootInterpolator
import androidx.compose.ui.util.lerp
import com.elitedarkkaiser.redmagic.ui.glassbar.GlassDrop
import com.elitedarkkaiser.redmagic.ui.glassbar.GlassPen
import com.google.android.material.materialswitch.MaterialSwitch
import androidx.compose.ui.graphics.Color as ComposeColor

// The app's View controls as pieces of clear glass, for as long as Liquid glass is on.

/** A button's fill: a piece of glass, or the plain shape it is set up as while glass is off. */
internal class GlassButtonFill(
    private val density: Float,
    /** What a button with no fill of its own has a little of, so its glass is seen. */
    private val clear: Int,
    /** The one that stands out has as much colour as a glass button that is on. */
    private val strong: Boolean
) : GradientDrawable() {
    private var base = Color.TRANSPARENT

    override fun setColor(argb: Int) {
        base = argb
        super.setColor(argb)
    }

    override fun draw(canvas: Canvas) {
        if (!GlassPrefs.on) return super.draw(canvas)
        val at = bounds
        val tint = when {
            base == Color.TRANSPARENT -> ComposeColor(clear).copy(alpha = 0.09f)
            strong -> ComposeColor(base).copy(alpha = GlassPrefs.onTint)
            else -> ComposeColor(base).copy(alpha = GlassPrefs.offTint)
        }
        val save = canvas.save()
        canvas.translate(at.left.toFloat(), at.top.toFloat())
        val width = at.width().toFloat()
        val height = at.height().toFloat()
        GlassPen.draw(canvas, width, height, density,
            listOf(GlassDrop(width / 2f, height / 2f, width, height, cornerRadius, tint)),
            alpha / 255f)
        canvas.restoreToCount(save)
    }
}

/** What a switch is drawn with. Its colours come from the switch, part way between while it moves. */
private abstract class GlassPart(context: Context, private val wide: Float, private val high: Float) : Drawable() {
    protected val density = context.resources.displayMetrics.density
    private var tints: ColorStateList? = null
    private var opacity = 1f

    abstract fun drop(width: Float, height: Float, color: Int): GlassDrop

    override fun draw(canvas: Canvas) {
        val color = tints?.getColorForState(state, tints!!.defaultColor) ?: return
        val at = bounds
        val save = canvas.save()
        canvas.translate(at.left.toFloat(), at.top.toFloat())
        val width = at.width().toFloat()
        val height = at.height().toFloat()
        GlassPen.draw(canvas, width, height, density, listOf(drop(width, height, color)), opacity)
        canvas.restoreToCount(save)
    }

    override fun setTintList(tint: ColorStateList?) {
        tints = tint
        invalidateSelf()
    }

    override fun setAlpha(alpha: Int) {
        opacity = alpha / 255f
        invalidateSelf()
    }

    override fun getIntrinsicWidth() = (wide * density).toInt()
    override fun getIntrinsicHeight() = (high * density).toInt()
    override fun setColorFilter(filter: ColorFilter?) = Unit
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Material's own track, 52 by 32. */
private class GlassTrack(context: Context, private val travel: () -> Float) : GlassPart(context, 52f, 32f) {
    override fun drop(width: Float, height: Float, color: Int) = GlassDrop(
        width / 2f, height / 2f, width, height, height / 2f,
        ComposeColor(color).copy(alpha = lerp(GlassPrefs.offTint, GlassPrefs.onTint, travel()))
    )
}

/** The thumb: a drop that stretches as it crosses, and swells under a finger. */
private class GlassThumb(private val context: Context, private val travel: () -> Float) : GlassPart(context, 32f, 32f) {
    private var held = 0f
    private var pressed = false
    private var swell: ValueAnimator? = null

    override fun drop(width: Float, height: Float, color: Int): GlassDrop {
        val e = travel()
        val across = (22f + 2f * e) * density * (1f + 2f * GlassPrefs.now.pressGrowth * held)
        val stretch = 9f * density * GlassPrefs.now.melt * 4f * e * (1f - e)
        return GlassDrop(width / 2f, height / 2f, across + stretch, across - stretch * 0.25f, across / 2f,
            ComposeColor(color).copy(alpha = 0.94f))
    }

    override fun isStateful() = true

    override fun onStateChange(state: IntArray): Boolean {
        val now = android.R.attr.state_pressed in state
        if (now != pressed) {
            pressed = now
            swell?.cancel()
            val to = if (now) 1f else 0f
            if (MotionPrefs.effective(context) == MotionPrefs.Preset.OFF) held = to
            else swell = ValueAnimator.ofFloat(held, to).apply {
                duration = 260L
                interpolator = OvershootInterpolator(1.6f)
                addUpdateListener { held = it.animatedValue as Float; invalidateSelf() }
                start()
            }
        }
        invalidateSelf()
        return true
    }
}

/** Swaps a switch between glass and Material's own drawing as Liquid glass is turned on and off. */
internal class GlassSwitch(private val switch: MaterialSwitch) {
    private val ownThumb = switch.thumbDrawable
    private val ownTrack = switch.trackDrawable
    private var worn = false
    var outline: ColorStateList? = null

    private val track = GlassTrack(switch.context, ::travel)
    private val thumb = GlassThumb(switch.context, ::travel)

    /** How far across the thumb is: 0 off, 1 on. */
    private fun travel(): Float {
        val track = track.bounds
        val room = track.width() - thumb.bounds.width()
        if (room <= 0) return if (switch.isChecked) 1f else 0f
        val from = (thumb.bounds.left - track.left) / room.toFloat()
        val rtl = switch.layoutDirection == android.view.View.LAYOUT_DIRECTION_RTL
        return (if (rtl) 1f - from else from).coerceIn(0f, 1f)
    }

    fun wear() {
        if (GlassPrefs.on != worn) {
            worn = GlassPrefs.on
            switch.trackDrawable = if (worn) track else ownTrack
            switch.thumbDrawable = if (worn) thumb else ownThumb
        }
        // On, the light along the glass's own edge is outline enough. Off, the track is nearly the
        // colour of the card, and needs one.
        val rest = outline
        switch.trackDecorationTintList = if (!worn || rest == null) rest else ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(Color.TRANSPARENT,
                rest.getColorForState(intArrayOf(-android.R.attr.state_checked), rest.defaultColor))
        )
        switch.invalidate()
    }
}

/** The thumb of a Material slider made of Views, as the one [GlassSlider] draws. */
internal class GlassSliderThumb(private val context: Context, private val color: Int) : Drawable() {
    private val density = context.resources.displayMetrics.density

    /** Material's slider makes its own copy from this, and does not check that there is one. */
    private val constant = object : ConstantState() {
        override fun newDrawable(): Drawable = GlassSliderThumb(context, color)
        override fun getChangingConfigurations() = 0
    }

    override fun getConstantState(): ConstantState = constant

    override fun draw(canvas: Canvas) {
        val at = bounds
        val save = canvas.save()
        canvas.translate(at.left.toFloat(), at.top.toFloat())
        val width = at.width().toFloat()
        val height = at.height().toFloat()
        GlassPen.draw(canvas, width, height, density, listOf(GlassDrop(width / 2f, height / 2f, width, height,
            height / 2f, sliderThumb(ComposeColor(color)))))
        canvas.restoreToCount(save)
    }

    override fun getIntrinsicWidth() = (38f * density).toInt()
    override fun getIntrinsicHeight() = (24f * density).toInt()
    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(filter: ColorFilter?) = Unit
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
