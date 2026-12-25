package com.elitedarkkaiser.redmagic.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import com.elitedarkkaiser.redmagic.ui.glassbar.DropColors
import com.elitedarkkaiser.redmagic.ui.glassbar.GlassDrop
import com.elitedarkkaiser.redmagic.ui.glassbar.GlassPress
import com.elitedarkkaiser.redmagic.ui.glassbar.drawMiddle
import com.elitedarkkaiser.redmagic.ui.glassbar.glassButton
import com.elitedarkkaiser.redmagic.ui.glassbar.go
import com.elitedarkkaiser.redmagic.ui.glassbar.overlayGlass
import com.elitedarkkaiser.redmagic.ui.glassbar.rememberGlassPresses
import com.elitedarkkaiser.redmagic.ui.glassbar.rememberGlyph
import com.elitedarkkaiser.redmagic.ui.glassbar.rememberStill
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

// The glass controls on Home's labels.

/** What [GlassLight] and [GlassLevels] stand in for a finger to find them. */
private val Touch = 48.dp

/**
 * One of the phone's lights as a round piece of glass that switches it: filled with the light's own
 * [colours] while it is [on]. A pattern's go round from the top left, as they do on the fan.
 */
@Composable
internal fun GlassLight(name: String, on: Boolean, colours: List<Int>, ink: DropColors, onSwitch: (Boolean) -> Unit) {
    val view = LocalView.current
    val still = rememberStill()
    val press = rememberGlassPresses(1).first()
    val icon = rememberGlyph(Icons.LED, 14.sp)
    val lit = remember { Animatable(if (on) 1f else 0f, 0.001f) }
    LaunchedEffect(on) { lit.go(if (on) 1f else 0f, spring(1f, 500f, 0.001f), still()) }
    // Kept while it goes out.
    val kept = remember { arrayOf(colours) }
    if (colours.isNotEmpty()) kept[0] = colours
    val shown = (colours.ifEmpty { kept[0] }).map { Color(it) }
    val fill = remember(shown) {
        when {
            shown.isEmpty() -> null
            shown.size == 1 -> SolidColor(shown[0])
            // Starting on the left and going over the top, and ending where it began.
            else -> Brush.sweepGradient(List(shown.size * 2 + 1) { i ->
                shown[((i + shown.size) / 2) % shown.size]
            })
        }
    }
    // Where dark and white show equally well, and red is still under white.
    val bright = shown.isNotEmpty() && shown.map { it.luminance() }.average() > 0.25
    Box(
        Modifier
            .size(Touch)
            .overlayGlass { box ->
                val across = LightSize.toPx() * (1f + GlassPress.Growth * press.grown)
                listOf(GlassDrop(box.width / 2f, box.height / 2f, across, across,
                    lerp(across / 2f, 11.dp.toPx(), press.squish), ink.fill(0f)))
            }
            .drawBehind {
                val at = lit.value.coerceIn(0f, 1f)
                val middle = Offset(size.width / 2f, size.height / 2f)
                val radius = LightSize.toPx() / 2f * (1f + GlassPress.Growth * press.grown) - 2.dp.toPx()
                if (fill != null && at > 0.01f) {
                    drawCircle(fill, radius * lerp(0.7f, 1f, at), middle, alpha = at)
                    if (GlassPrefs.on) {
                        // The light that a drop catches.
                        val from = Offset(middle.x - radius * 0.3f, middle.y - radius * 0.5f)
                        drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.5f), Color.Transparent),
                            from, radius * 0.9f), radius * lerp(0.7f, 1f, at), middle, alpha = at)
                    }
                }
                drawMiddle(icon, middle.x, middle.y,
                    androidx.compose.ui.graphics.lerp(ink.ink(0f), if (bright) Color(0xFF15181C) else Color.White, at))
            }
            .semantics {
                contentDescription = name
                stateDescription = if (on) "On" else "Off"
            }
            .glassButton(press, if (on) "Turn off" else "Turn on") {
                UiHaptics.perform(view, if (on) UiHaptics.Kind.TOGGLE_OFF else UiHaptics.Kind.TOGGLE_ON)
                onSwitch(!on)
            }
    )
}

private val LightSize = 34.dp
private const val Levels = 5

/** Which level is under [x], of a row [width] wide. */
internal fun levelUnder(x: Float, width: Float): Int =
    if (width <= 0f) 1 else (floor(x / width * Levels).toInt() + 1).coerceIn(1, Levels)

/**
 * The fan's level as five bars, each taller than the one before, [level] of them lit. A tap on one
 * sets it, and so does a finger drawn along them, once it is let go.
 */
@Composable
internal fun GlassLevels(level: Int, ink: DropColors, onSet: (Int) -> Unit) {
    val view = LocalView.current
    val still = rememberStill()
    val set by rememberUpdatedState(onSet)
    // The one under the finger, or -1.
    var under by remember { mutableIntStateOf(-1) }
    val shown = if (under >= 0) under else level
    val filled = remember { Animatable(level.toFloat(), 0.001f) }
    LaunchedEffect(shown) { filled.go(shown.toFloat(), spring(0.9f, 600f, 0.001f), still()) }
    Box(
        Modifier
            .fillMaxWidth()
            .height(Touch)
            .overlayGlass { size ->
                val gap = 5.dp.toPx()
                val wide = (size.width - gap * (Levels - 1)) / Levels
                List(Levels) { i ->
                    val tall = lerp(14.dp.toPx(), 34.dp.toPx(), i / (Levels - 1f))
                    val base = size.height - 6.dp.toPx()
                    GlassDrop(i * (wide + gap) + wide / 2f, base - tall / 2f, wide, tall,
                        minOf(wide / 2f, 7.dp.toPx()), ink.fill((filled.value - i).coerceIn(0f, 1f)))
                }
            }
            .semantics {
                contentDescription = "Fan level"
                stateDescription = if (level > 0) "$level of $Levels" else "Off"
                progressBarRangeInfo = ProgressBarRangeInfo(level.toFloat(), 0f..Levels.toFloat(), Levels - 1)
                setProgress { to ->
                    val wanted = to.roundToInt().coerceIn(1, Levels)
                    if (wanted != level) set(wanted)
                    wanted != level
                }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    fun at(x: Float) {
                        val now = levelUnder(x, size.width.toFloat())
                        if (now == under) return
                        under = now
                        UiHaptics.perform(view, UiHaptics.Kind.TICK)
                    }
                    var dragging = false
                    try {
                        at(down.position.x)
                        while (true) {
                            val finger = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (!finger.pressed) {
                                // Taken over by the page, it comes up already used.
                                if (!finger.isConsumed) { finger.consume(); set(under) }
                                break
                            }
                            val along = abs(finger.position.x - down.position.x)
                            val over = abs(finger.position.y - down.position.y)
                            if (!dragging && over > viewConfiguration.touchSlop && over > along) break
                            if (!dragging && along > viewConfiguration.touchSlop) dragging = true
                            if (dragging) { finger.consume(); at(finger.position.x) }
                        }
                    } finally {
                        under = -1
                    }
                }
            }
    )
}
