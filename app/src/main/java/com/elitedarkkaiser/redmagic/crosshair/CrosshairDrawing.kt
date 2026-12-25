package com.elitedarkkaiser.redmagic.crosshair

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import kotlin.math.max
import kotlin.math.roundToInt

internal enum class CrosshairStyle(val key: String, val label: String) {
    OPEN("open", "Open cross"),
    OPEN_DOT("open_dot", "Open cross with dot"),
    CROSS("cross", "Cross"),
    TEE("tee", "T shape"),
    DOT("dot", "Dot"),
    CIRCLE("circle", "Circle"),
    CIRCLE_DOT("circle_dot", "Circle with dot"),
    ARROW("arrow", "Arrow")
}

/** Draws a crosshair about a point, the same for the game and the style picker. */
internal class CrosshairDrawing(private val density: Float) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val arrow = Path()

    /** Even, so that it has as many pixels on either side of the middle of an even screen. */
    private fun even(px: Float) = max(1, (px / 2f).roundToInt()) * 2

    /** Kept to a quarter of the size, past which the shapes run together. */
    private fun line(look: CrosshairLook) = even(look.thicknessDp.toFloat().coerceAtMost(look.sizeDp / 4f) * density)

    private fun edge(look: CrosshairLook) = if (look.outline) max(1, density.toInt() / 2).toFloat() else 0f

    /** The side of a square that holds all of [look]. */
    fun side(look: CrosshairLook): Int =
        even(look.sizeDp * density) + 2 * (edge(look).toInt() + line(look))

    fun draw(canvas: Canvas, look: CrosshairLook, x: Float, y: Float) {
        val edge = edge(look)
        if (edge > 0f) draw(canvas, look, x, y, edge, Color.BLACK)
        draw(canvas, look, x, y, 0f, Color.BLACK or look.rgb)
    }

    /** One pass of it: every part [grow] pixels larger all round, in [color]. */
    private fun draw(canvas: Canvas, look: CrosshairLook, x: Float, y: Float, grow: Float, color: Int) {
        val line = line(look).toFloat()
        val radius = even(look.sizeDp * density) / 2f
        val half = line / 2f
        // Whole pixels, or the ends of the lines would be blurred.
        val gap = max(line, (radius * 0.35f).roundToInt().toFloat())
        val point = line * 0.75f
        paint.color = color
        paint.style = Paint.Style.FILL

        fun bar(left: Float, top: Float, right: Float, bottom: Float) =
            canvas.drawRect(x + left - grow, y + top - grow, x + right + grow, y + bottom + grow, paint)
        fun dot(r: Float) = canvas.drawCircle(x, y, r + grow, paint)
        fun open(top: Boolean) {
            if (top) bar(-half, -radius, half, -gap)
            bar(-half, gap, half, radius)
            bar(-radius, -half, -gap, half)
            bar(gap, -half, radius, half)
        }
        fun ring() {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = line + grow * 2
            canvas.drawCircle(x, y, radius - half, paint)
            paint.style = Paint.Style.FILL
        }

        when (look.style) {
            CrosshairStyle.OPEN -> open(top = true)
            CrosshairStyle.OPEN_DOT -> { open(top = true); dot(point) }
            CrosshairStyle.CROSS -> { bar(-half, -radius, half, radius); bar(-radius, -half, radius, half) }
            CrosshairStyle.TEE -> open(top = false)
            CrosshairStyle.DOT -> dot(max(half, radius * 0.3f))
            CrosshairStyle.CIRCLE -> ring()
            CrosshairStyle.CIRCLE_DOT -> { ring(); dot(point) }
            CrosshairStyle.ARROW -> {
                // Its tip is the middle: what is aimed at is just above it.
                arrow.rewind()
                arrow.moveTo(x - radius * 0.7f, y + half + radius * 0.8f)
                arrow.lineTo(x, y + half)
                arrow.lineTo(x + radius * 0.7f, y + half + radius * 0.8f)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = line + grow * 2
                paint.strokeJoin = Paint.Join.ROUND
                paint.strokeCap = Paint.Cap.ROUND
                canvas.drawPath(arrow, paint)
                paint.style = Paint.Style.FILL
            }
        }
    }
}

/** The crosshair in the middle of a view just large enough for it. */
internal class CrosshairView(context: Context, look: CrosshairLook) : View(context) {
    private val drawing = CrosshairDrawing(resources.displayMetrics.density)
    var look: CrosshairLook = look
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }
    val side: Int get() = drawing.side(look)

    override fun onDraw(canvas: Canvas) = drawing.draw(canvas, look, width / 2f, height / 2f)
}
