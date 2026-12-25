package com.elitedarkkaiser.redmagic.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.core.graphics.ColorUtils
import com.elitedarkkaiser.redmagic.gametrigger.NativeTgkLayout
import com.elitedarkkaiser.redmagic.gametrigger.NativeTgkOrientationMapping
import com.elitedarkkaiser.redmagic.gametrigger.NativeTgkRect
import com.elitedarkkaiser.redmagic.gametrigger.NativeTgkStorage
import com.elitedarkkaiser.redmagic.gametrigger.NativeTgkTriggerBehavior
import com.elitedarkkaiser.redmagic.ui.glassbar.DropColors
import com.elitedarkkaiser.redmagic.ui.glassbar.GlassItem
import com.elitedarkkaiser.redmagic.ui.glassbar.GlassRow
import com.elitedarkkaiser.redmagic.ui.glassbar.drawMiddle
import com.elitedarkkaiser.redmagic.ui.glassbar.rememberLabel
import com.elitedarkkaiser.redmagic.ui.glassbar.rememberStill

// What a game's page and the floating editor both have of a trigger mapping.

/** The colours of L and R everywhere they are shown. */
internal val LeftColor = Color(232, 88, 101)
internal val RightColor = Color(77, 153, 246)

/** The clear glass of the mapping screens, in the theme's colours. */
internal fun glassInk(m3: M3) = DropColors(
    offFill = Color(ColorUtils.blendARGB(m3.surfaceContainerHighest, m3.onSurface, 0.12f)),
    onFill = Color(m3.primary),
    offInk = Color(m3.onSurface),
    onInk = Color(m3.onPrimary),
    surface = Color(m3.surface)
)

/** L or R, to say which of them the rest is about. */
@Composable
internal fun TriggerSides(left: Boolean, ink: DropColors, onPick: (left: Boolean) -> Unit) {
    GlassRow(listOf(
        GlassItem("Left trigger", label = "Left (L)", on = left, tint = LeftColor, choice = true) { onPick(true) },
        GlassItem("Right trigger", label = "Right (R)", on = !left, tint = RightColor, choice = true) { onPick(false) }
    ), ink)
}

/** What pressing a trigger does. Rapid fire goes with a tap and with drag aim, and brings its count out. */
@Composable
internal fun TriggerActions(
    left: Boolean,
    behavior: NativeTgkTriggerBehavior,
    count: Int,
    ink: DropColors,
    textColor: Color,
    onChange: (NativeTgkTriggerBehavior, Int) -> Unit
) {
    val long = behavior == NativeTgkTriggerBehavior.LONG_PRESS
    val drag = behavior.isDragAim
    val rapid = behavior.isRapidFire
    val range = NativeTgkStorage.rapidFireRange
    // Where the count is while a finger is on the plus or minus. It is kept once that is let go.
    var counting by remember(left, behavior, count) {
        mutableIntStateOf(count.takeIf { it in range } ?: NativeTgkStorage.DEFAULT_RAPID_FIRE_COUNT)
    }
    // The count to go back to when rapid fire is turned on again.
    val last = remember(left) { intArrayOf(NativeTgkStorage.DEFAULT_RAPID_FIRE_COUNT) }
    if (rapid && count in range) last[0] = count

    // Letting go of plus or minus is for what it was pressed on, which another finger can have changed.
    val now = rememberUpdatedState(left to behavior)
    fun keep() { if (now.value == left to behavior) onChange(behavior, counting) }

    fun pick(drag: Boolean, rapid: Boolean) = onChange(when {
        drag && rapid -> NativeTgkTriggerBehavior.DRAG_AIM_RAPID_FIRE
        drag -> NativeTgkTriggerBehavior.DRAG_AIM
        rapid -> NativeTgkTriggerBehavior.RAPID_FIRE
        else -> NativeTgkTriggerBehavior.SINGLE_TOUCH
    }, if (rapid) last[0] else 0)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        fun choice(name: String, glyph: String, on: Boolean, click: () -> Unit) =
            GlassItem(name, glyph, name, on, weight = if (on) 2.4f else 1f, choice = true, click = click)
        GlassRow(listOf(
            choice("Single touch", Icons.TAP, !long && !drag) { pick(drag = false, rapid = rapid) },
            choice("Long press", Icons.HOLD, long) { onChange(NativeTgkTriggerBehavior.LONG_PRESS, 0) },
            choice("Drag aim", Icons.TARGET, drag) { pick(drag = true, rapid = rapid) }
        ), ink)
        GlassRow(listOf(
            GlassItem(if (rapid) "Rapid fire, on" else "Rapid fire, off", Icons.RAPID, "Rapid fire", rapid,
                enabled = !long, weight = if (rapid) 2.2f else 3f) { pick(drag, !rapid) },
            GlassItem("Fewer taps", Icons.MINUS, enabled = counting > range.first, shown = rapid,
                released = { keep() }) {
                counting = (counting - 1).coerceIn(range)
            },
            GlassItem("$counting taps", label = "$counting", shown = rapid, click = null),
            GlassItem("More taps", Icons.PLUS, enabled = counting < range.last, shown = rapid,
                released = { keep() }) {
                counting = (counting + 1).coerceIn(range)
            }
        ), ink)
        BasicText(when (behavior) {
            NativeTgkTriggerBehavior.SINGLE_TOUCH -> "One tap per press."
            NativeTgkTriggerBehavior.LONG_PRESS -> "Touches for as long as you hold the trigger."
            NativeTgkTriggerBehavior.RAPID_FIRE -> "Taps up to $counting times while you hold."
            NativeTgkTriggerBehavior.DRAG_AIM -> "Hold it, then swipe on the right to aim. Only one trigger can have it."
            NativeTgkTriggerBehavior.DRAG_AIM_RAPID_FIRE -> "Swipe on the right to aim. Taps up to $counting times."
        }, style = TextStyle(textColor, 13.sp))
    }
}

/** A game's layouts. What can be done with the one in use comes out of the end of it. */
@Composable
internal fun LayoutRows(
    layouts: List<NativeTgkLayout>,
    activeId: String,
    ink: DropColors,
    onPick: (NativeTgkLayout) -> Unit,
    onCopy: () -> Unit,
    onRename: (() -> Unit)? = null,
    onRemove: (() -> Unit)? = null
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        layouts.forEach { layout ->
            key(layout.id) {
                val on = layout.id == activeId
                val name = if (layout.name.length > 18) layout.name.take(17).trimEnd() + "…" else layout.name
                GlassRow(listOfNotNull(
                    GlassItem(layout.name, if (on) Icons.CHECK else Icons.LAYOUTS, name, on, weight = 4f,
                        choice = true) { onPick(layout) },
                    GlassItem("Copy this layout", Icons.COPY, weight = 0.9f,
                        shown = on && layouts.size < NativeTgkStorage.MAX_LAYOUTS_PER_PROFILE, click = onCopy),
                    onRename?.let { GlassItem("Rename this layout", Icons.RENAME, weight = 0.9f, shown = on, click = it) },
                    onRemove?.let { GlassItem("Remove this layout", Icons.TRASH, weight = 0.9f,
                        shown = on && layouts.size > 1, click = it) }
                ), ink)
            }
        }
    }
}

/** The phone's screen with L and R where they are on it, or where they would go. */
@Composable
internal fun TargetPicture(
    mapping: NativeTgkOrientationMapping?,
    landscape: Boolean,
    m3: M3,
    modifier: Modifier = Modifier,
    small: Boolean = false
) {
    val still = rememberStill()()
    val turn by animateFloatAsState(if (landscape) 1f else 0f, if (still) snap() else spring(0.8f, 280f), label = "turn")
    val placed = mapping?.isComplete() == true
    fun at(rect: NativeTgkRect?, x: Float) = rect?.takeIf { placed }?.let {
        Offset((it.left + it.right) / 2f / it.captureWidth, (it.top + it.bottom) / 2f / it.captureHeight)
    } ?: Offset(x, 0.7f)
    val move = if (still) snap<Offset>() else spring(0.7f, 260f)
    val left by animateOffsetAsState(at(mapping?.left, 0.2f), move, label = "left")
    val right by animateOffsetAsState(at(mapping?.right, 0.8f), move, label = "right")
    val glass = Color(m3.onSurface)
    val names = listOf(rememberLabel("L", 13.sp), rememberLabel("R", 13.sp))
    Canvas(modifier) {
        val wide = lerp(ScreenShort, ScreenLong, turn)
        val high = lerp(ScreenLong, ScreenShort, turn)
        val line = (if (small) 1.5f else 2f).dp.toPx()
        val scale = minOf((size.width - line) / wide, (size.height - line) / high)
        val screen = Size(wide * scale, high * scale)
        val start = Offset((size.width - screen.width) / 2f, (size.height - screen.height) / 2f)
        val corner = CornerRadius((if (small) 4f else 16f).dp.toPx())
        drawRoundRect(glass.copy(alpha = 0.07f), start, screen, corner)
        drawRoundRect(glass.copy(alpha = if (placed) 0.45f else 0.25f), start, screen, corner, Stroke(line))
        val reach = (if (small) 3.5f else 15f).dp.toPx()
        listOf(left to LeftColor, right to RightColor).forEachIndexed { i, (point, color) ->
            // Whole inside the screen, for a button right at its edge.
            val x = start.x + (point.x * screen.width).coerceIn(reach, (screen.width - reach).coerceAtLeast(reach))
            val y = start.y + (point.y * screen.height).coerceIn(reach, (screen.height - reach).coerceAtLeast(reach))
            if (placed) drawCircle(color, reach, Offset(x, y))
            else if (!small) drawCircle(color, reach, Offset(x, y),
                style = Stroke(line, pathEffect = PathEffect.dashPathEffect(floatArrayOf(line * 2.5f, line * 2f))))
            if (!small) drawMiddle(names[i], x, y, if (placed) Color.White else color)
        }
    }
}

/** The 10 Pro's screen, in px. Only its shape matters here. */
private const val ScreenLong = 2688f
private const val ScreenShort = 1216f
