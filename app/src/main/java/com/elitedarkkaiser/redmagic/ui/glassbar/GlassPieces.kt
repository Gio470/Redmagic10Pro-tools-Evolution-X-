package com.elitedarkkaiser.redmagic.ui.glassbar

// Buttons made of clear glass, for the app's pages and the trigger editor that floats over a game.
// Pieces next to each other give way to a finger, split and run together. The motion is
// MaterialGlass's, modified for Redmagic Tools: https://github.com/Rahkeen/MaterialGlass
// Copyright (c) 2026 Rikin Marfatia. MIT License: see assets/MATERIAL_GLASS_LICENSE.txt.

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import com.elitedarkkaiser.redmagic.ui.GlassPrefs
import com.elitedarkkaiser.redmagic.ui.Icons
import com.elitedarkkaiser.redmagic.ui.UiHaptics

/** One piece of a [GlassRow]. */
internal class GlassItem(
    val description: String,
    val glyph: String? = null,
    val label: String? = null,
    /** Lit: the one picked, or something that is on. */
    val on: Boolean = false,
    /** What it is lit in, where that is not the theme's own colour. It is written on in white. */
    val tint: Color? = null,
    val enabled: Boolean = true,
    /** Its share of the row. */
    val weight: Float = 1f,
    /** A piece that is not there now goes back into the one beside it. */
    val shown: Boolean = true,
    /** One of several to pick from, which a screen reader is told. */
    val choice: Boolean = false,
    /** Goes on for as long as it is held, and then calls this. */
    val released: (() -> Unit)? = null,
    val longClick: (() -> Unit)? = null,
    /** Null for a piece that only says something. */
    val click: (() -> Unit)?
)

/**
 * A row of glass buttons that fills its width. The number of [items] does not change: one that
 * comes and goes is not [GlassItem.shown]. A name that does not fit is left out until it does.
 */
@Composable
internal fun GlassRow(
    items: List<GlassItem>,
    ink: DropColors,
    modifier: Modifier = Modifier,
    height: Dp = 44.dp,
    /** Each icon over its name, with every name shown, in place of side by side. */
    stacked: Boolean = false,
    /** Off where what is clicked answers a finger itself. */
    haptics: Boolean = true
) {
    val count = items.size
    val still = rememberStill()
    val view = LocalView.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val presses = rememberGlassPresses(count)
    val lit = remember(count) { items.map { Animatable(if (it.on) 1f else 0f, 0.001f) } }
    val there = remember(count) { items.map { Animatable(if (it.shown) 1f else 0f, 0.001f) } }
    val share = remember(count) { items.map { Animatable(it.weight, 0.001f) } }
    items.forEachIndexed { i, item ->
        key(i) {
            LaunchedEffect(item.on) { lit[i].go(if (item.on) 1f else 0f, spring(0.9f, 420f, 0.001f), still()) }
            LaunchedEffect(item.shown) { there[i].go(if (item.shown) 1f else 0f, travelSpring(item.shown), still()) }
            LaunchedEffect(item.weight) { share[i].go(item.weight, spring(0.75f, 320f, 0.001f), still()) }
        }
    }
    val glyphs = items.mapIndexed { i, item -> key(i) { item.glyph?.let { rememberGlyph(it, if (stacked) 20.sp else 15.sp) } } }
    val labels = items.mapIndexed { i, item -> key(i) { item.label?.let { rememberLabel(it, if (stacked) 12.sp else 13.sp) } } }

    /** Each piece's left edge and width, in px. A pressed one takes its room from those beside it. */
    fun Density.row(width: Float): FloatArray {
        val part = FloatArray(count) { there[it].value.coerceIn(0f, 1f) }
        val space = RowGap.toPx()
        var gaps = 0f
        for (i in 1 until count) gaps += space * part[i - 1] * part[i]
        var all = 0f
        for (i in 0 until count) all += share[i].value.coerceAtLeast(0f) * part[i]
        val each = if (all > 0f) (width - gaps).coerceAtLeast(0f) / all else 0f
        val widths = FloatArray(count) { each * share[it].value.coerceAtLeast(0f) * part[it] }
        for (i in 0 until count) {
            val sides = listOf(i - 1, i + 1).filter { it in 0 until count && part[it] > 0.5f }
            if (sides.isEmpty()) continue
            val gain = presses[i].grown * GlassPress.Growth * minOf(each * share[i].value, height.toPx() * 1.6f)
            widths[i] += gain
            sides.forEach { widths[it] -= gain / sides.size }
        }
        var x = 0f
        return FloatArray(count * 2).also { out ->
            for (i in 0 until count) {
                val w = widths[i].coerceAtLeast(0f)
                out[i * 2] = if (rtl) width - x - w else x
                out[i * 2 + 1] = w
                x += w + if (i + 1 < count) space * part[i] * part[i + 1] else 0f
            }
        }
    }
    fun shade(i: Int): Color {
        val item = items[i]
        val at = lit[i].value.coerceIn(0f, 1f)
        val plain = ink.fill(if (item.tint == null) at else 0f)
        val colour = item.tint?.let { androidx.compose.ui.graphics.lerp(plain, it.copy(alpha = GlassPrefs.onTint), at) } ?: plain
        return if (item.enabled) colour else colour.copy(alpha = colour.alpha * 0.55f)
    }

    Layout(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .overlayGlass { size ->
                val at = row(size.width)
                val round = height.value / 2f
                buildList {
                    for (i in 0 until count) {
                        val e = there[i].value.coerceIn(0f, 1f)
                        if (at[i * 2 + 1] < 1f || e < 0.01f) continue
                        val press = presses[i]
                        val inner = lerp(minOf(10f, round), round, lit[i].value.coerceIn(0f, 1f))
                        fun corner(rest: Float) =
                            lerp(rest, minOf(13f, round), press.squish).coerceAtLeast(0f).dp.toPx()
                        val first = (0 until i).none { there[it].value > 0.5f }
                        val last = (i + 1 until count).none { there[it].value > 0.5f }
                        val start = corner(if (first) round else inner)
                        val end = corner(if (last) round else inner)
                        val left = if (rtl) end else start
                        val right = if (rtl) start else end
                        add(GlassDrop(
                            at[i * 2] + at[i * 2 + 1] / 2f, size.height / 2f, at[i * 2 + 1],
                            size.height * (1f + GlassPress.Growth * press.grown) * travelScale(e),
                            floatArrayOf(left, right, right, left), shade(i), travelMerge(e).dp.toPx()
                        ))
                    }
                }
            }
            .drawBehind {
                val at = row(size.width)
                for (i in 0 until count) {
                    val item = items[i]
                    val shown = travelContent(there[i].value) * if (item.enabled) 1f else 0.4f
                    if (shown < 0.01f) continue
                    val on = lit[i].value.coerceIn(0f, 1f)
                    val color = if (item.tint == null) ink.ink(on)
                        else androidx.compose.ui.graphics.lerp(ink.ink(0f), Color.White, on)
                    val middle = at[i * 2] + at[i * 2 + 1] / 2f
                    val y = size.height / 2f
                    val icon = glyphs[i]
                    val name = labels[i]
                    when {
                        icon == null -> name?.let { drawMiddle(it, middle, y, color, shown) }
                        name == null -> drawMiddle(icon, middle, y, color, shown)
                        stacked -> {
                            drawMiddle(icon, middle, y - 9.dp.toPx(), color, shown)
                            val low = y + 15.dp.toPx()
                            val fit = ((at[i * 2 + 1] - 10.dp.toPx()) / name.size.width).coerceIn(0.6f, 1f)
                            scale(fit, Offset(middle, low)) { drawMiddle(name, middle, low, color, shown) }
                        }
                        else -> {
                            // The name comes in as the piece gets wide enough for it.
                            val space = 7.dp.toPx()
                            val need = icon.size.width + space + name.size.width
                            val fits = ((at[i * 2 + 1] - 14.dp.toPx() - need) / 11.dp.toPx() + 1f).coerceIn(0f, 1f)
                            val lead = if (rtl) 1f else -1f
                            val half = need / 2f
                            drawMiddle(icon, middle + lead * (half - icon.size.width / 2f) * fits, y, color, shown)
                            drawMiddle(name, middle - lead * (half - name.size.width / 2f), y, color, shown * fits * fits)
                        }
                    }
                }
            },
        content = {
            items.forEachIndexed { i, item ->
                key(i) {
                    val says = Modifier.semantics {
                        contentDescription = item.description
                        if (item.choice) selected = item.on
                    }
                    val click = item.click
                    Box(when {
                        click == null || !item.shown -> if (item.shown) says else Modifier
                        item.released != null -> says.glassRepeat(presses[i], item.enabled, {
                            UiHaptics.perform(view, UiHaptics.Kind.TICK)
                            click()
                        }, item.released)
                        else -> says.glassButton(presses[i], item.description, item.enabled,
                            if (item.choice) Role.RadioButton else Role.Button, item.longClick) {
                            if (item.choice && item.on) return@glassButton
                            if (haptics) UiHaptics.perform(view, if (item.choice) UiHaptics.Kind.NAV else UiHaptics.Kind.TAP)
                            click()
                        }
                    })
                }
            }
        }
    ) { measurables, constraints ->
        // Where the pieces will be once they are still, which is what a finger is aimed at.
        val shownCount = items.count { it.shown }
        val room = (constraints.maxWidth - RowGap.roundToPx() * (shownCount - 1).coerceAtLeast(0)).coerceAtLeast(0)
        val all = items.sumOf { if (it.shown) it.weight.toDouble() else 0.0 }.toFloat().coerceAtLeast(0.001f)
        val widths = items.map { if (it.shown) (room * it.weight / all).toInt() else 0 }
        val boxes = measurables.mapIndexed { i, m -> m.measure(Constraints.fixed(widths[i], constraints.maxHeight)) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            var x = 0
            boxes.forEachIndexed { i, box ->
                if (items[i].shown) {
                    box.placeRelative(x, 0)
                    x += widths[i] + RowGap.roundToPx()
                }
            }
        }
    }
}

/**
 * Four arrows about a button that says how far each goes. One that is pressed runs into the middle
 * like a drop, and goes on for as long as it is held.
 */
@Composable
internal fun GlassPad(
    step: String,
    ink: DropColors,
    enabled: Boolean,
    onStep: () -> Unit,
    onMove: (dx: Int, dy: Int) -> Unit,
    onMoved: () -> Unit,
    modifier: Modifier = Modifier
) {
    val view = LocalView.current
    val presses = rememberGlassPresses(5)
    val arrows = listOf(Icons.ARROW_UP, Icons.ARROW_RIGHT, Icons.ARROW_DOWN, Icons.ARROW_LEFT)
        .map { rememberGlyph(it, 16.sp) }
    val label = rememberLabel(step, 13.sp)
    val ways = PadWays
    Box(
        modifier
            .size(PadSize)
            .overlayGlass { size ->
                val x = size.width / 2f
                val y = size.height / 2f
                List(5) { i ->
                    val press = presses[i]
                    val grown = 1f + GlassPress.Growth * press.grown
                    if (i == 4) GlassDrop(x, y, 50.dp.toPx() * grown, 50.dp.toPx() * grown,
                        lerp(19f, 14f, press.squish).dp.toPx(), ink.fill(1f))
                    else {
                        val far = (PadReach.value - 5f * press.squish).dp.toPx()
                        val across = PadButton.toPx() * grown
                        val fill = ink.fill(0f)
                        GlassDrop(x + ways[i].first * far, y + ways[i].second * far, across, across, across / 2f,
                            if (enabled) fill else fill.copy(alpha = fill.alpha * 0.55f),
                            (20f * GlassPrefs.now.melt * press.squish.coerceIn(0f, 1f)).dp.toPx())
                    }
                }
            }
            .drawBehind {
                val x = size.width / 2f
                val y = size.height / 2f
                arrows.forEachIndexed { i, arrow ->
                    val far = (PadReach.value - 5f * presses[i].squish).dp.toPx()
                    drawMiddle(arrow, x + ways[i].first * far, y + ways[i].second * far, ink.ink(0f), if (enabled) 1f else 0.4f)
                }
                drawMiddle(label, x, y, ink.ink(1f))
            },
        contentAlignment = Alignment.Center
    ) {
        listOf("Move up", "Move right", "Move down", "Move left").forEachIndexed { i, name ->
            val (dx, dy) = ways[i]
            Box(Modifier.absoluteOffset(PadReach * dx, PadReach * dy).size(PadButton + 4.dp)
                .semantics { contentDescription = name }
                .glassRepeat(presses[i], enabled, {
                    UiHaptics.perform(view, UiHaptics.Kind.TICK)
                    onMove(dx, dy)
                }, onMoved))
        }
        Box(Modifier.size(50.dp)
            .semantics { contentDescription = "Step size $step. Tap to change." }
            .glassButton(presses[4], "Change") {
                UiHaptics.perform(view, UiHaptics.Kind.TAP)
                onStep()
            })
    }
}

/** Between the pieces of a [GlassRow]. */
private val RowGap = 4.dp

/** The arrows go where they point, whichever way the language is read. */
private val PadWays = listOf(0 to -1, 1 to 0, 0 to 1, -1 to 0)
private val PadSize = 156.dp
private val PadButton = 46.dp
private val PadReach = 54.dp

/** One round button. */
@Composable
internal fun GlassRound(
    glyph: String,
    description: String,
    ink: DropColors,
    modifier: Modifier = Modifier,
    on: Boolean = false,
    size: Dp = 40.dp,
    /** What takes a finger, with the glass in the middle of it. */
    room: Dp = size,
    /** What a tap does, where [description] says something else. */
    action: String = description,
    onClick: () -> Unit
) {
    val view = LocalView.current
    val press = rememberGlassPresses(1).first()
    val icon = rememberGlyph(glyph, 15.sp)
    val lit = if (on) 1f else 0f
    Box(
        modifier
            .size(room)
            .overlayGlass { box ->
                val across = size.toPx() * (1f + GlassPress.Growth * press.grown)
                listOf(GlassDrop(box.width / 2f, box.height / 2f, across, across,
                    lerp(across / 2f, 12.dp.toPx(), press.squish), ink.fill(lit)))
            }
            .drawBehind { drawMiddle(icon, this.size.width / 2f, this.size.height / 2f, ink.ink(lit)) }
            .semantics { contentDescription = description }
            .glassButton(press, action) {
                UiHaptics.perform(view, UiHaptics.Kind.TAP)
                onClick()
            }
    )
}
