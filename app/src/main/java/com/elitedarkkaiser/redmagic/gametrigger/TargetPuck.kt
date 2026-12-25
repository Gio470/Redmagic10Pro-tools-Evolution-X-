package com.elitedarkkaiser.redmagic.gametrigger

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import android.view.View
import android.view.animation.OvershootInterpolator
import androidx.core.graphics.ColorUtils
import com.elitedarkkaiser.redmagic.ui.GlassPrefs
import com.elitedarkkaiser.redmagic.ui.MotionPrefs
import kotlin.math.roundToInt

/** L or R over the game: a drop of coloured glass, clear enough to see the button it is put on. */
@SuppressLint("ViewConstructor")
internal class TargetPuck(context: Context, private val label: String, private val color: Int) : View(context) {
    private val density = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        textSize = 17f * density
        typeface = android.graphics.Typeface.DEFAULT_BOLD
        setShadowLayer(3f * density, 0f, 0f, 0x80000000.toInt())
    }
    private var picked: Boolean? = null

    init { setLayerType(LAYER_TYPE_HARDWARE, null) }

    /** The one the arrows move is the larger, with a whole white edge. */
    fun setPicked(on: Boolean) {
        if (picked == on) return
        val first = picked == null
        picked = on
        val to = if (on) 1f else 0.82f
        animate().cancel()
        if (first || MotionPrefs.effective(context) == MotionPrefs.Preset.OFF) {
            scaleX = to
            scaleY = to
        } else animate().scaleX(to).scaleY(to).setDuration(260L).setInterpolator(OvershootInterpolator(2.5f)).start()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        if (w == 0 || h == 0) return
        val x = w / 2f
        val y = h / 2f
        if (!GlassPrefs.on) {
            fill.color = ColorUtils.setAlphaComponent(color, 200)
            edge.color = Color.WHITE
            return
        }
        // Clearest in the middle, where the game's own button is.
        val tint = GlassPrefs.now.markerTint * 255f
        fill.shader = RadialGradient(x, y, w / 2f, intArrayOf(
            ColorUtils.setAlphaComponent(color, (tint * 0.49f).roundToInt()),
            ColorUtils.setAlphaComponent(color, tint.roundToInt())
        ), floatArrayOf(0.25f, 1f), Shader.TileMode.CLAMP)
        // Light from the top left, and from the bottom right.
        val dim = ColorUtils.setAlphaComponent(Color.WHITE, 60)
        edge.shader = SweepGradient(x, y,
            intArrayOf(dim, Color.WHITE, dim, dim, Color.WHITE, dim),
            floatArrayOf(0f, 0.125f, 0.25f, 0.5f, 0.625f, 0.75f))
    }

    override fun onDraw(canvas: Canvas) {
        val x = width / 2f
        val y = height / 2f
        val line = (if (picked == true) 3f else 2f) * density
        // Room for the edge, and for growing a little past its size.
        val reach = minOf(x, y) - line / 2f - 3f * density
        canvas.drawCircle(x, y, reach, fill)
        edge.strokeWidth = line
        if (picked == true) {
            ink.style = Paint.Style.STROKE
            ink.strokeWidth = line
            canvas.drawCircle(x, y, reach, ink)
            ink.style = Paint.Style.FILL
        } else canvas.drawCircle(x, y, reach, edge)
        // The letter over a dot that marks where the touch goes.
        canvas.drawText(label, x, y - 6f * density, ink)
        canvas.drawCircle(x, y, 2.5f * density, ink)
    }
}
