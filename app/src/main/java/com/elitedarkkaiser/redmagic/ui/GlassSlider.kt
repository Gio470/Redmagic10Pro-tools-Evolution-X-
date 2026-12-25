package com.elitedarkkaiser.redmagic.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import com.elitedarkkaiser.redmagic.ui.glassbar.GlassDrop
import com.elitedarkkaiser.redmagic.ui.glassbar.drawGlass

// A slider of clear glass: a drop on a tube that fills up behind it.

/** The room the drop takes at each end of the slider, which is half of how wide it is. */
internal val GlassThumbWidth = 38.dp

/** The drop's colour: the accent, lighter, so it stands out from the part that is filled with it. */
internal fun sliderThumb(accent: Color) = lerp(accent, Color.White, 0.35f).copy(alpha = 0.94f)

/** Draws it over the whole width, [fraction] of the way along. [held] is 1 under a finger. */
internal fun DrawScope.drawGlassSlider(
    fraction: Float,
    held: Float,
    /** The stops it snaps to, as fractions. */
    stops: List<Float>,
    rtl: Boolean,
    accent: Color,
    quiet: Color,
    stop: Color,
    stopFilled: Color,
    alpha: Float = 1f
) {
    val half = GlassThumbWidth.toPx() / 2f
    val high = 12.dp.toPx()
    val y = size.height / 2f
    fun at(f: Float) = half + (size.width - half * 2f) * (if (rtl) 1f - f else f)
    val x = at(fraction)
    val round = high / 2f
    // Set apart from a card of nearly its own colour, or the empty part is not seen on one.
    val empty = lerp(quiet, stop.copy(alpha = 1f), 0.14f).copy(alpha = GlassPrefs.offTint)
    // Square where they meet, which is under the drop.
    val leftColor = if (rtl) empty else accent.copy(alpha = GlassPrefs.onTint)
    val rightColor = if (rtl) accent.copy(alpha = GlassPrefs.onTint) else empty
    drawGlass(listOf(
        GlassDrop(x / 2f, y, x, high, floatArrayOf(round, 0f, 0f, round), leftColor),
        GlassDrop((x + size.width) / 2f, y, size.width - x, high, floatArrayOf(0f, round, round, 0f), rightColor)
    ), alpha = alpha)
    stops.forEach {
        val filled = it <= fraction
        drawCircle(if (filled) stopFilled else stop, 1.75.dp.toPx(), Offset(at(it), y), alpha = 0.7f * alpha)
    }
    val grown = 1f + 2f * GlassPrefs.now.pressGrowth * held
    val wide = GlassThumbWidth.toPx() * (1f + (grown - 1f) * 0.5f)
    val tall = 24.dp.toPx() * grown
    drawGlass(listOf(GlassDrop(x.coerceIn(wide / 2f, maxOf(wide / 2f, size.width - wide / 2f)), y, wide, tall, tall / 2f, sliderThumb(accent))), alpha = alpha)
}
