package com.elitedarkkaiser.redmagic.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.elitedarkkaiser.redmagic.LedColor
import com.elitedarkkaiser.redmagic.crosshair.Crosshair
import com.elitedarkkaiser.redmagic.crosshair.CrosshairDrawing
import com.elitedarkkaiser.redmagic.crosshair.CrosshairLook
import com.elitedarkkaiser.redmagic.crosshair.CrosshairStyle
import kotlin.math.abs

/** The controls on the Crosshair tab of the trigger editor's menu. */
internal object CrosshairUi {
    val colours = listOf(5 to "Green", 6 to "Cyan", Crosshair.WHITE to "White", 4 to "Yellow",
        1 to "Red", 9 to "Pink", 3 to "Orange", 8 to "Purple")

    /** Every shape, to pick from. */
    fun shapes(parent: LinearLayout, refreshers: MutableList<() -> Unit>, look: () -> CrosshairLook,
        change: (CrosshairLook) -> Unit) = parent.grid(CrosshairStyle.entries.map { style ->
        StyleTile(parent.context, style) { change(look().copy(style = style)) }
            .also { tile -> refreshers += { tile.picked = look().style == style } }
    })

    /** A swatch for each of [colours]. */
    fun swatches(parent: LinearLayout, colours: List<Pair<Int, String>>, refreshers: MutableList<() -> Unit>,
        look: () -> CrosshairLook, change: (CrosshairLook) -> Unit) = parent.grid(colours.map { (id, name) ->
        val context = parent.context
        val m3 = M3(context)
        val circle = CycleSwatch(context).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        FrameLayout(context).apply {
            isFocusable = true
            addView(circle, FrameLayout.LayoutParams(m3.dp(48), m3.dp(48), Gravity.CENTER))
            setOnClickListener { UiHaptics.perform(this, UiHaptics.Kind.TAP); change(look().copy(color = id)) }
            m3.springPress(this)
            refreshers += {
                val picked = look().color == id
                circle.setSwatch(listOf(ColorPaletteDialog.hex(LedColor.rgb(id) ?: 0xFFFFFF)), picked)
                isSelected = picked
                contentDescription = name + if (picked) ", selected" else ""
            }
        }
    })

    /** Four to a row, 56dp tall. */
    private fun LinearLayout.grid(views: List<View>) = views.chunked(4).forEach { chunk ->
        val m3 = M3(context)
        addView(LinearLayout(context).apply {
            // A row that is not full is filled up, or its views would be wider than the others.
            (chunk + List(4 - chunk.size) { View(context) }).forEachIndexed { i, view ->
                addView(view, LinearLayout.LayoutParams(0, m3.dp(56), 1f).apply {
                    topMargin = m3.dp(3); bottomMargin = m3.dp(3)
                    if (i > 0) marginStart = m3.dp(6)
                })
            }
        })
    }

    /** The arrows, as the trigger editor has them: the step in the middle, tapped to change it. */
    fun position(parent: LinearLayout, refreshers: MutableList<() -> Unit>, move: (Int, Int) -> Unit) {
        val context = parent.context
        val m3 = M3(context)
        var step = 1
        fun arrow(glyph: String, name: String, dx: Int, dy: Int) = FrameLayout(context).apply {
            addView(TextView(context).apply {
                text = glyph
                gravity = Gravity.CENTER
                m3.styleGlyph(this, 15f, m3.onSurface)
                background = m3.filled(m3.surfaceContainerHighest, 20, m3.onSurface)
                isClickable = false
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, FrameLayout.LayoutParams(m3.dp(44), m3.dp(44), Gravity.CENTER))
            contentDescription = name
            isFocusable = true
            setOnClickListener {
                UiHaptics.perform(this, UiHaptics.Kind.TAP)
                val (x, y) = Crosshair.shift(context)
                move(x + dx * step, y + dy * step)
            }
            m3.springPress(this)
        }
        val size = TextView(context).apply {
            gravity = Gravity.CENTER
            m3.styleText(this, M3.Type.labelLarge, m3.onPrimaryContainer)
            background = m3.filled(m3.primaryContainer, 22, m3.onPrimaryContainer)
            fun say() { text = "$step px"; contentDescription = "Step size $step pixels. Tap to change." }
            say()
            setOnClickListener {
                step = when (step) { 1 -> 5; 5 -> 20; else -> 1 }
                say()
            }
        }
        fun row(vararg cells: View?) = LinearLayout(context).apply {
            gravity = Gravity.CENTER
            cells.forEach { addView(it ?: View(context), LinearLayout.LayoutParams(m3.dp(60), m3.dp(52))) }
        }
        val where = TextView(context).apply {
            gravity = Gravity.CENTER
            m3.styleText(this, M3.Type.labelLarge, m3.onSurface)
            setPadding(0, 0, 0, m3.dp(6))
        }
        val centre = M3Dialog.textButton(context, "Back to the middle") { move(0, 0) }
        refreshers += {
            val (x, y) = Crosshair.shift(context)
            where.text = listOfNotNull(
                if (x != 0) "${abs(x)} px ${if (x > 0) "right" else "left"}" else null,
                if (y != 0) "${abs(y)} px ${if (y > 0) "down" else "up"}" else null
            ).joinToString(", ").ifEmpty { "In the middle" }
            centre.isEnabled = x != 0 || y != 0
            centre.alpha = if (centre.isEnabled) 1f else M3.Metrics.disabledAlpha
        }
        parent.apply {
            addView(where)
            addView(row(null, arrow(Icons.ARROW_UP, "Move up", 0, -1), null))
            addView(row(arrow(Icons.ARROW_LEFT, "Move left", -1, 0), size, arrow(Icons.ARROW_RIGHT, "Move right", 1, 0)))
            addView(row(null, arrow(Icons.ARROW_DOWN, "Move down", 0, 1), null))
            addView(centre, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { gravity = Gravity.CENTER_HORIZONTAL })
        }
    }

    /** One shape to pick, drawn as it is. */
    @SuppressLint("ViewConstructor")
    private class StyleTile(context: Context, private val style: CrosshairStyle, pick: () -> Unit) : View(context) {
        private val m3 = M3(context)
        private val drawing = CrosshairDrawing(resources.displayMetrics.density)
        var picked = false
            set(value) {
                if (field == value && background != null) return
                field = value
                isSelected = value
                contentDescription = style.label + if (value) ", selected" else ""
                background = m3.filled(if (value) m3.primary else m3.surfaceContainerHighest, if (value) 16 else 24,
                    if (value) m3.onPrimary else m3.onSurface)
                invalidate()
            }

        init {
            isFocusable = true
            setOnClickListener {
                UiSounds.play(context, UiSounds.Sound.CLICK)
                UiHaptics.perform(this, UiHaptics.Kind.TAP)
                pick()
            }
            m3.springPress(this)
        }

        override fun onDraw(canvas: Canvas) {
            val ink = (if (picked) m3.onPrimary else m3.onSurface) and 0xFFFFFF
            // Not a light's colour, so it is given as it is: see CrosshairLook.rgb.
            // The arrow hangs from the middle, which in a tile looks low.
            val up = if (style == CrosshairStyle.ARROW) m3.dp(6) else 0
            drawing.draw(canvas, CrosshairLook(style, 1 shl 24 or ink, 26, 2, 100, false), width / 2f, height / 2f - up)
        }
    }
}
