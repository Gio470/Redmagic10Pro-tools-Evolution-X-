package com.elitedarkkaiser.redmagic.ui.glassbar

// Glass controls that stand over the bottom bar. What they do and how they move comes from
// MaterialGlass's demos (radial menu, media controls, button group and toolbar), modified for
// Redmagic Tools: https://github.com/Rahkeen/MaterialGlass
// Copyright (c) 2026 Rikin Marfatia. MIT License: see assets/MATERIAL_GLASS_LICENSE.txt.

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.fastRoundToInt
import androidx.compose.ui.util.lerp
import com.elitedarkkaiser.redmagic.ui.GlassPrefs
import com.elitedarkkaiser.redmagic.ui.GlassTint
import com.elitedarkkaiser.redmagic.ui.Icons
import com.elitedarkkaiser.redmagic.ui.MotionPrefs
import com.elitedarkkaiser.redmagic.ui.UiHaptics
import com.kyant.backdrop.Backdrop
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * What the glass controls over the bar show and do. MainActivity fills this in as pages open and
 * the device is read; the controls draw whatever it says.
 */
@Stable
class GlassControls {
    /** On or off of the page that is open, or null for a page that has no such thing. */
    var power by mutableStateOf<Power?>(null)

    /** Whether [power]'s feature is on. */
    var powerOn by mutableStateOf(false)

    /** False while the feature is not to be switched, as in the middle of a change. */
    var powerReady by mutableStateOf(true)

    /** The Fan page is open: its own controls, in place of the power button. */
    var fan by mutableStateOf<Fan?>(null)

    /** Which of the three light pages is open, or -1. */
    var light by mutableIntStateOf(-1)
    var onLight: (Int) -> Unit = {}

    /** Home's quick menu, or null where there is none. */
    var quick by mutableStateOf<List<Quick>?>(null)

    /** What the open page is for, as a button of its own, or null for a page without one. */
    var action by mutableStateOf<Action?>(null)

    class Action(val glyph: String, val label: String, val run: () -> Unit)

    class Power(val name: String, val toggle: (Boolean) -> Unit)

    @Stable
    class Fan(
        /** 0 to 5, from state. */
        val level: () -> Int,
        /** One level up or down. */
        val step: (Int) -> Unit
    ) {
        /** Whether the fan has a level to change, which the buttons at the sides do. */
        var manual by mutableStateOf(false)

        /** Whether automatic fan control has the level, and the buttons wait. */
        var automatic by mutableStateOf(false)

        /** The level something other than the user keeps the fan from going below, or 0. */
        var held by mutableStateOf(0)
    }

    class Quick(
        val glyph: String,
        /** What pressing it would do now, asked each time the menu opens. */
        val label: () -> String,
        val run: () -> Unit
    )
}

/** The colours of a piece of glass, off and on, and of what is written on each. */
internal class DropColors(
    private val offFill: Color,
    private val onFill: Color,
    private val offInk: Color,
    private val onInk: Color,
    /** What it all stands on, which the theme's own tint is worked out against. */
    private val surface: Color
) {
    constructor(colors: GlassBottomBarColors) :
        this(colors.container, colors.tintSource, colors.onSurface, colors.onButtonOn, colors.background)

    /** [offFill] with Dynamic tint on: the colour the bars' glass is washed with. */
    private val themedFill by lazy(LazyThreadSafetyMode.NONE) {
        Color(GlassTint.themedWash(surface.toArgb(), onFill.toArgb(), surface.luminance() > 0.5f))
    }

    /** [on] of the way to on. How much of the colour is on the glass goes up with it. */
    fun fill(on: Float): Color {
        val at = on.coerceIn(0f, 1f)
        val off = if (GlassPrefs.on && GlassPrefs.now.themedTint) themedFill else offFill
        return lerp(off, onFill, at).copy(alpha = lerp(GlassPrefs.offTint, GlassPrefs.onTint, at))
    }

    fun ink(on: Float): Color = lerp(offInk, onInk, on.coerceIn(0f, 1f))
}

/** Motion is off, in Settings or for the whole phone. */
@Composable
internal fun rememberStill(): () -> Boolean {
    val context = LocalContext.current
    return remember(context) { { MotionPrefs.effective(context) == MotionPrefs.Preset.OFF } }
}

@Composable
internal fun rememberGlassPresses(count: Int): List<GlassPress> {
    val scope = rememberCoroutineScope()
    val still = rememberStill()
    return remember(count) { List(count) { GlassPress(scope, still) } }
}

/** An icon, measured once and drawn wherever a piece has got to. */
@Composable
internal fun rememberGlyph(glyph: String, size: TextUnit): TextLayoutResult {
    val measurer = rememberTextMeasurer()
    val face = faSolid()
    return remember(glyph, size, measurer, face) {
        measurer.measure(glyph, TextStyle(fontFamily = face, fontSize = size))
    }
}

@Composable
internal fun rememberLabel(text: String, size: TextUnit, weight: FontWeight = FontWeight.SemiBold): TextLayoutResult {
    val measurer = rememberTextMeasurer()
    return remember(text, size, weight, measurer) {
        measurer.measure(text, TextStyle(fontSize = size, fontWeight = weight), maxLines = 1)
    }
}

/** Draws [text] with its middle at [x], [y]. */
internal fun DrawScope.drawMiddle(text: TextLayoutResult, x: Float, y: Float, color: Color, alpha: Float = 1f,
    turn: Float = 0f) {
    if (alpha < 0.01f) return
    val at = Offset(x - text.size.width / 2f, y - text.size.height / 2f)
    if (turn == 0f) drawText(text, color, at, alpha)
    else rotate(turn, Offset(x, y)) { drawText(text, color, at, alpha) }
}

/** Where the bar's top edge is, up from the bottom of the screen and over the navigation inset. */
internal fun barTop(docked: Boolean): Dp = if (docked) 64.dp else 76.dp

/**
 * Stands [content] over the bottom bar, [above] from the bottom of the screen, and has it leave
 * with the bar as the page scrolls. Moved by placing it and not by a layer, so its glass goes on
 * showing what is really behind it.
 */
@Composable
private fun BoxScope.OverBar(
    visible: Boolean,
    collapse: BarCollapseState,
    above: Dp,
    /** The height of the surface, which may be more than what is seen of it. */
    height: Dp,
    content: @Composable BoxScope.() -> Unit
) {
    val still = rememberStill()
    val shown = remember { Animatable(0f) }
    LaunchedEffect(visible) { shown.go(if (visible) 1f else 0f, spring(1f, 380f, 0.001f), still()) }
    val wanted by rememberUpdatedState(visible)
    val there by remember { derivedStateOf { wanted || shown.value > 0f } }
    if (!there) return
    val away by remember(collapse) { derivedStateOf { collapse.progress > 0.998f } }
    Box(
        Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .height(height)
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                layout(placeable.width, placeable.height) {
                    if (!away) {
                        val gone = collapse.progress.coerceIn(0f, 1f)
                        val down = (above + height).toPx() * smoothstep(0f, 0.9f, gone) +
                            24.dp.toPx() * (1f - shown.value)
                        placeable.place(0, (down - above.toPx()).fastRoundToInt())
                    }
                }
            }
            .graphicsLayer { alpha = shown.value.coerceIn(0f, 1f) },
        content = content
    )
}

/** All of the controls over the bar. They are drawn over the bar and under anything that covers it. */
@Composable
internal fun BoxScope.GlassControlsLayer(
    controls: GlassControls,
    colors: GlassBottomBarColors,
    backdrop: Backdrop?,
    effects: GlassPrefs.Effects,
    collapse: BarCollapseState,
    docked: Boolean,
    navigationInset: Dp,
    ready: Boolean,
    pageOpen: Boolean
) {
    val top = barTop(docked) + navigationInset
    val ink = remember(colors) { DropColors(colors) }

    // The last ones shown, for while they are on their way out.
    val fanKept = remember { arrayOfNulls<GlassControls.Fan>(1) }
    controls.fan?.let { fanKept[0] = it }
    OverBar(controls.fan != null && pageOpen, collapse, top + 12.dp - ControlMargin, FanHeight + ControlMargin * 2) {
        fanKept[0]?.let { FanControl(controls, it, ink, backdrop, effects) }
    }

    val lightKept = remember { intArrayOf(0) }
    if (controls.light >= 0) lightKept[0] = controls.light
    OverBar(controls.light >= 0 && pageOpen, collapse, top + 12.dp - ControlMargin, SwitcherHeight + ControlMargin * 2) {
        LightSwitcher(lightKept[0], { controls.onLight(it) }, ink, backdrop, effects)
    }

    val actionKept = remember { arrayOfNulls<GlassControls.Action>(1) }
    controls.action?.let { actionKept[0] = it }
    OverBar(controls.action != null && pageOpen, collapse, top + 12.dp - ControlMargin, ActionHeight + ControlMargin * 2) {
        actionKept[0]?.let { ActionControl(controls, it, ink, backdrop, effects) }
    }

    val quickKept = remember { arrayOf<List<GlassControls.Quick>>(emptyList()) }
    controls.quick?.let { quickKept[0] = it }
    val quickShowing = controls.quick != null && !pageOpen && ready
    QuickMenu(quickShowing, quickKept[0], ink, backdrop, effects, collapse, top + 14.dp)
}

/** Room round a control for it to swell into, and for its edges to run together in. */
private val ControlMargin = 14.dp

// ---- Fan ----------------------------------------------------------------------------------------

private val FanHeight = 72.dp
private const val FanLevels = 5

/**
 * On or off in the middle, with the level the fan is at under it, and one level down or up at the
 * sides, which come out of it.
 */
@Composable
private fun FanControl(
    controls: GlassControls,
    fan: GlassControls.Fan,
    ink: DropColors,
    backdrop: Backdrop?,
    effects: GlassPrefs.Effects
) {
    val still = rememberStill()
    val view = LocalView.current
    val on = controls.powerOn
    val sides = on && fan.manual
    val out = remember { Animatable(if (sides) 1f else 0f, 0.001f) }
    val lit = remember { Animatable(if (on) 1f else 0f, 0.001f) }
    LaunchedEffect(sides) { out.go(if (sides) 1f else 0f, travelSpring(sides), still()) }
    LaunchedEffect(on) { lit.go(if (on) 1f else 0f, spring(1f, 900f, 0.001f), still()) }
    val level = maxOf(fan.level(), fan.held)
    val filled = remember { Animatable(level.toFloat(), 0.001f) }
    LaunchedEffect(level) { filled.go(level.toFloat(), spring(1f, 500f, 0.001f), still()) }
    val (minus, middle, plus) = rememberGlassPresses(3)
    val minusGlyph = rememberGlyph(Icons.MINUS, 20.sp)
    val powerGlyph = rememberGlyph(Icons.POWER, 28.sp)
    val plusGlyph = rememberGlyph(Icons.PLUS, 20.sp)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    /** The three pieces' left edges and widths, minus first, in dp from the middle of the row. */
    fun row(): FloatArray {
        val e = out.value.coerceAtLeast(0f)
        val sideGain = 56f * GlassPress.Growth
        val midGain = 100f * GlassPress.Growth
        val left = 56f + sideGain * minus.grown - midGain / 2f * middle.shove
        val right = 56f + sideGain * plus.grown - midGain / 2f * middle.shove
        val mid = (100f + midGain * middle.grown - sideGain * (minus.shove + plus.shove)).coerceAtLeast(0f)
        // The gaps stay 8dp while a piece grows, and give when it takes its neighbours' room.
        val gapLeft = 8f - sideGain * (minus.grown - minus.shove) - midGain / 2f * (middle.grown - middle.shove)
        val gapRight = 8f - sideGain * (plus.grown - plus.shove) - midGain / 2f * (middle.grown - middle.shove)
        val midAt = e * (left + gapLeft)
        val rightAt = midAt + mid - right + e * (right + gapRight)
        val start = -maxOf(midAt + mid, rightAt + right) / 2f
        return floatArrayOf(start, left, start + midAt, mid, start + rightAt, right)
    }

    Box(
        Modifier
            .fillMaxSize()
            .meltingGlass(backdrop, effects, GlassEdge.Large) { size ->
                val at = row()
                val e = out.value
                val on = lit.value
                val y = size.height / 2f
                fun drop(i: Int, press: GlassPress, scale: Float, radius: Float, squared: Float, tint: Color): GlassDrop {
                    val x = (at[i * 2] + at[i * 2 + 1] / 2f) * (if (rtl) -1f else 1f)
                    return GlassDrop(
                        size.width / 2f + x.dp.toPx(), y,
                        at[i * 2 + 1].coerceAtLeast(0f).dp.toPx() * scale,
                        72.dp.toPx() * (1f + GlassPress.Growth * press.grown) * scale,
                        lerp(radius, squared, press.squish).dp.toPx() * scale, tint,
                        travelMerge(e).dp.toPx()
                    )
                }
                val side = travelScale(e)
                val square = pressedCorner(72f)
                buildList {
                    if (side > 0.01f) {
                        add(drop(0, minus, side, 36f, square, ink.fill(0f)))
                    }
                    add(drop(1, middle, 1f, lerp(36f, 22f, on.coerceIn(0f, 1f)), 18f, ink.fill(on)))
                    if (side > 0.01f) {
                        add(drop(2, plus, side, 36f, square, ink.fill(0f)))
                    }
                }
            }
            .drawBehind {
                val at = row()
                val shown = travelContent(out.value)
                val held = fan.automatic
                fun x(i: Int) = size.width / 2f +
                    ((at[i * 2] + at[i * 2 + 1] / 2f) * (if (rtl) -1f else 1f)).dp.toPx()
                val y = size.height / 2f
                drawMiddle(minusGlyph, x(0), y, ink.ink(0f), shown * if (held || level <= 1) 0.4f else 1f)
                drawMiddle(plusGlyph, x(2), y, ink.ink(0f), shown * if (held || level >= FanLevels) 0.4f else 1f)
                val up = lit.value.coerceIn(0f, 1f)
                drawMiddle(powerGlyph, x(1), y - 8.dp.toPx() * up, ink.ink(lit.value))
                drawLevel(x(1), y + 19.dp.toPx(), filled.value, ink.ink(lit.value), up, rtl)
            },
        contentAlignment = Alignment.Center
    ) {
        fun step(by: Int) {
            UiHaptics.perform(view, UiHaptics.Kind.TICK)
            fan.step(by)
        }
        if (sides) {
            Box(Modifier.offset(x = -(92.dp)).size(64.dp, 72.dp)
                .semantics { contentDescription = "Lower fan speed" }
                .glassButton(minus, "Lower") { step(-1) })
            Box(Modifier.offset(x = 92.dp).size(64.dp, 72.dp)
                .semantics { contentDescription = "Raise fan speed" }
                .glassButton(plus, "Raise") { step(1) })
        }
        Box(Modifier.size(if (sides) 104.dp else 112.dp, 72.dp)
            .semantics {
                contentDescription = "Fan"
                stateDescription = if (on) "On, level $level of $FanLevels" else "Off"
            }
            .glassButton(middle, if (on) "Turn off" else "Turn on") { toggle(controls, view) })
    }
}

/** The fan's level as a row of short bars with its middle at [x], [y], [level] of them full. */
private fun DrawScope.drawLevel(x: Float, y: Float, level: Float, color: Color, alpha: Float, rtl: Boolean) {
    if (alpha < 0.01f) return
    val bar = Size(9.dp.toPx(), 4.dp.toPx())
    val pitch = bar.width + 4.dp.toPx()
    for (i in 0 until FanLevels) {
        val from = (i - (FanLevels - 1) / 2f) * pitch * (if (rtl) -1f else 1f)
        drawRoundRect(
            color, Offset(x + from - bar.width / 2f, y - bar.height / 2f), bar, CornerRadius(bar.height / 2f),
            alpha = alpha * lerp(0.28f, 1f, (level - i).coerceIn(0f, 1f))
        )
    }
}

/** Switches the open page's feature, with the feel of the switch it stands for. */
internal fun toggle(controls: GlassControls, view: android.view.View) {
    if (!controls.powerReady) return
    val on = !controls.powerOn
    UiHaptics.perform(view, if (on) UiHaptics.Kind.TOGGLE_ON else UiHaptics.Kind.TOGGLE_OFF)
    controls.power?.toggle?.invoke(on)
}

// ---- A page's own button -------------------------------------------------------------------------

private val ActionHeight = 60.dp

/** What the page is for, as one button in the middle. It grows and shrinks to what it says. */
@Composable
private fun ActionControl(
    controls: GlassControls,
    action: GlassControls.Action,
    ink: DropColors,
    backdrop: Backdrop?,
    effects: GlassPrefs.Effects
) {
    val still = rememberStill()
    val view = LocalView.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val press = rememberGlassPresses(1).first()
    val glyph = rememberGlyph(action.glyph, 18.sp)
    val label = rememberLabel(action.label, 16.sp)
    val needs = with(LocalDensity.current) { (glyph.size.width + label.size.width).toDp().value } + 62f
    val wide = remember { Animatable(needs, 0.1f) }
    LaunchedEffect(needs) { wide.go(needs, spring(0.75f, 320f, 0.1f), still()) }
    Box(
        Modifier
            .fillMaxSize()
            .meltingGlass(backdrop, effects) { size ->
                val gain = 60f * GlassPress.Growth * press.grown
                listOf(GlassDrop(size.width / 2f, size.height / 2f, (wide.value + gain).dp.toPx(),
                    (60f + gain).dp.toPx(), lerp(30f, 18f, press.squish).dp.toPx(), ink.fill(1f)))
            }
            .drawBehind {
                val half = (glyph.size.width + 10.dp.toPx() + label.size.width) / 2f
                val turn = if (rtl) -1f else 1f
                drawMiddle(glyph, size.width / 2f - turn * (half - glyph.size.width / 2f), size.height / 2f, ink.ink(1f))
                drawMiddle(label, size.width / 2f + turn * (half - label.size.width / 2f), size.height / 2f, ink.ink(1f))
            },
        contentAlignment = Alignment.Center
    ) {
        Box(Modifier.size(needs.dp, 60.dp)
            .semantics { contentDescription = action.label }
            .glassButton(press, action.label) {
                // Not once it is on its way out: the page it was for has been left.
                controls.action?.takeIf { it.label == action.label }?.let {
                    UiHaptics.perform(view, UiHaptics.Kind.TAP)
                    it.run()
                }
            })
    }
}

// ---- Lights -------------------------------------------------------------------------------------

private val SwitcherHeight = 56.dp
private val LightNames = listOf("Fan", "Logo", "Triggers")
private val LightGlyphs = listOf(Icons.FAN, Icons.LOGO, Icons.LED)

/** The three light pages, one press apart. */
@Composable
private fun LightSwitcher(
    selected: Int,
    onPick: (Int) -> Unit,
    ink: DropColors,
    backdrop: Backdrop?,
    effects: GlassPrefs.Effects
) {
    val still = rememberStill()
    val view = LocalView.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val picked = List(3) { i -> remember { Animatable(if (i == selected) 1f else 0f, 0.001f) } }
    picked.forEachIndexed { i, at ->
        LaunchedEffect(selected) { at.go(if (i == selected) 1f else 0f, spring(0.9f, 400f, 0.001f), still()) }
    }
    val presses = rememberGlassPresses(3)
    val glyphs = LightGlyphs.map { rememberGlyph(it, 17.sp) }
    val names = LightNames.map { rememberLabel(it, 14.sp) }

    /** Each button's left edge and width, in px. A pressed one takes its room from those beside it. */
    fun Density.row(width: Float): FloatArray {
        val gap = 4.dp.toPx()
        val room = minOf(width - 24.dp.toPx(), 420.dp.toPx())
        val each = (room - gap * 2f) / 3f
        val widths = floatArrayOf(each, each, each)
        presses.forEachIndexed { i, press ->
            val gain = press.grown * GlassPress.Growth * each
            widths[i] += gain
            if (i == 1) {
                widths[0] -= gain / 2f
                widths[2] -= gain / 2f
            } else widths[1] -= gain
        }
        var x = (width - room) / 2f
        return FloatArray(6).also { out ->
            widths.forEachIndexed { i, w ->
                out[i * 2] = if (rtl) width - x - w else x
                out[i * 2 + 1] = w
                x += w + gap
            }
        }
    }

    Layout(
        modifier = Modifier
            .fillMaxSize()
            .meltingGlass(backdrop, effects) { size ->
                val at = row(size.width)
                List(3) { i ->
                    val on = picked[i].value
                    val inner = lerp(8f, 28f, on)
                    val press = presses[i]
                    fun corner(rest: Float) = lerp(rest, 16f, press.squish).coerceAtLeast(0f).dp.toPx()
                    val start = corner(if (i == 0) 28f else inner)
                    val end = corner(if (i == 2) 28f else inner)
                    val left = if (rtl) end else start
                    val right = if (rtl) start else end
                    GlassDrop(
                        at[i * 2] + at[i * 2 + 1] / 2f, size.height / 2f,
                        at[i * 2 + 1], 56.dp.toPx() * (1f + GlassPress.Growth * press.grown),
                        floatArrayOf(left, right, right, left), ink.fill(on)
                    )
                }
            }
            .drawBehind {
                val at = row(size.width)
                repeat(3) { i ->
                    val color = ink.ink(picked[i].value)
                    val middle = at[i * 2] + at[i * 2 + 1] / 2f
                    val gap = 8.dp.toPx()
                    val icon = glyphs[i].size.width
                    val name = names[i].size.width
                    // The icon alone where the name would not fit beside it.
                    if (icon + gap + name > at[i * 2 + 1] - 12.dp.toPx()) {
                        drawMiddle(glyphs[i], middle, size.height / 2f, color)
                    } else {
                        val lead = if (rtl) 1f else -1f
                        val half = (icon + gap + name) / 2f
                        drawMiddle(glyphs[i], middle + lead * (half - icon / 2f), size.height / 2f, color)
                        drawMiddle(names[i], middle - lead * (half - name / 2f), size.height / 2f, color)
                    }
                }
            },
        content = {
            LightNames.forEachIndexed { i, name ->
                Box(Modifier
                    .semantics {
                        contentDescription = "$name light"
                        this.selected = i == selected
                    }
                    .glassButton(presses[i], "Open") {
                        if (i != selected) {
                            UiHaptics.perform(view, UiHaptics.Kind.NAV)
                            onPick(i)
                        }
                    })
            }
        }
    ) { measurables, constraints ->
        val gap = 4.dp.roundToPx()
        val room = minOf(constraints.maxWidth - 24.dp.roundToPx(), 420.dp.roundToPx())
        val each = ((room - gap * 2) / 3).coerceAtLeast(0)
        val high = SwitcherHeight.roundToPx()
        val boxes = measurables.map { it.measure(Constraints.fixed(each, high)) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            boxes.forEachIndexed { i, box ->
                box.placeRelative((constraints.maxWidth - room) / 2 + i * (each + gap), (constraints.maxHeight - high) / 2)
            }
        }
    }
}

// ---- Quick menu ---------------------------------------------------------------------------------

/** The button on Home that opens to a few things worth doing from there. */
@Composable
private fun BoxScope.QuickMenu(
    visible: Boolean,
    actions: List<GlassControls.Quick>,
    ink: DropColors,
    backdrop: Backdrop?,
    effects: GlassPrefs.Effects,
    collapse: BarCollapseState,
    above: Dp
) {
    val count = actions.size
    if (count == 0) return
    val still = rememberStill()
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    var open by remember { mutableStateOf(false) }
    var words by remember { mutableStateOf(List(count) { "" }) }
    val button = remember { Animatable(0f, 0.001f) }
    val items = remember(count) { List(count) { Animatable(0f, 0.001f) } }
    val moving = remember { arrayOfNulls<Job>(1) }

    fun turn(to: Boolean) {
        if (open == to) return
        if (to) words = actions.map { it.label() }
        open = to
        moving[0]?.cancel()
        moving[0] = scope.launch {
            launch { button.go(if (to) 1f else 0f, travelSpring(to), still()) }
            items.forEachIndexed { i, item ->
                launch {
                    if (!still()) delay((if (to) i else count - 1 - i) * 40L)
                    item.go(if (to) 1f else 0f, travelSpring(to), still())
                }
            }
        }
    }
    LaunchedEffect(visible) { if (!visible) turn(false) }
    BackHandler(enabled = open) { turn(false) }

    // Closed, the surface is no larger than the button: glass costs by its size.
    val spread by remember(items) { derivedStateOf { open || items.any { it.value > 0.001f } } }
    if (open) {
        Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { turn(false) } })
    }

    val presses = rememberGlassPresses(count + 1)
    val plus = rememberGlyph(Icons.PLUS, 22.sp)
    val glyphs = actions.map { rememberGlyph(it.glyph, 18.sp) }
    val labels = words.map { rememberLabel(it, 15.sp) }
    val density = LocalDensity.current
    val widest = with(density) { (labels.maxOfOrNull { it.size.width } ?: 0).toDp() }

    // Where everything is, in dp. Up is negative, from the bottom of the button.
    val menu = remember(count) { MenuGeometry(count, presses, button, items) }
    // Smaller where there is not the height for them, as on a phone on its side.
    val room = LocalConfiguration.current.screenHeightDp - above.value - 56f - 8f - 12f
    val fit = (room / (count * 60f)).coerceIn(0.6f, 1f)
    val fitNow by rememberUpdatedState(fit)
    val closedSize = 56.dp + ControlMargin * 2
    val height = if (spread) (56f + 8f + count * 60f * fit + 12f).dp + ControlMargin * 2 else closedSize

    OverBar(visible, collapse, above - ControlMargin, height) {
        val width = if (spread) (56.dp + widest) * (1f + GlassPress.Growth) + 60.dp else 56.dp + ControlMargin * 2
        Box(
            Modifier
                .align(Alignment.BottomEnd)
                .size(width, height)
                .meltingGlass(backdrop, effects) { size ->
                    val spots = menu.place(open, fit) { labels[it].size.width.toDp().value }
                    List(count + 1) { j ->
                        val spot = spots[j]
                        val fromEnd = (EndInset.value + spot.width / 2f).dp.toPx()
                        val scale = if (j == 0) 1f else travelScale(items[j - 1].value)
                        GlassDrop(
                            if (rtl) fromEnd else size.width - fromEnd,
                            size.height - (ControlMargin.value - spot.middle).dp.toPx(),
                            spot.width.dp.toPx() * scale, spot.height.dp.toPx() * scale,
                            spot.corner.dp.toPx() * scale,
                            ink.fill(if (j == 0) button.value else 0f),
                            if (j == 0) 0f else travelMerge(items[j - 1].value).dp.toPx()
                        )
                    }.filter { it.width > 1f && it.height > 1f }
                }
                .drawBehind {
                    val spots = menu.place(open, fit) { labels[it].size.width.toDp().value }
                    val towardEnd = if (rtl) -1f else 1f
                    for (i in 0 until count) {
                        val shown = travelContent(items[i].value)
                        if (shown <= 0f) continue
                        val spot = spots[i + 1]
                        val fromEnd = (EndInset.value + spot.width / 2f).dp.toPx()
                        val middle = if (rtl) fromEnd else size.width - fromEnd
                        val y = size.height - (ControlMargin.value - spot.middle).dp.toPx()
                        val gap = 12.dp.toPx()
                        val half = (glyphs[i].size.width + gap + labels[i].size.width) / 2f
                        drawMiddle(glyphs[i], middle - towardEnd * (half - glyphs[i].size.width / 2f), y, ink.ink(0f), shown)
                        drawMiddle(labels[i], middle + towardEnd * (half - labels[i].size.width / 2f), y, ink.ink(0f), shown)
                    }
                    val spot = spots[0]
                    val fromEnd = (EndInset.value + spot.width / 2f).dp.toPx()
                    drawMiddle(
                        plus, if (rtl) fromEnd else size.width - fromEnd,
                        size.height - (ControlMargin.value - spot.middle).dp.toPx(),
                        ink.ink(button.value), turn = 45f * button.value
                    )
                }
        ) {
            // Only the button's own room while closed: the glass is still going back in for a moment,
            // and what is under it is the page's again.
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .size(if (open) width else closedSize, if (open) height else closedSize)
                    // One finger for all of it, so it can go down on one action and up on another.
                    .pointerInput(count, rtl) {
                        /** 0 the button, 1 and up the actions, -1 none of them. */
                        fun at(p: Offset): Int {
                            val fromEnd = if (rtl) p.x else size.width - p.x
                            val up = (size.height - p.y).toDp().value - ControlMargin.value
                            if (fromEnd < 0f || up < -8f) return -1
                            if (up <= 60f) return if (fromEnd <= 76.dp.toPx()) 0 else -1
                            val i = ((up - 62f) / (60f * fitNow)).toInt()
                            return if (open && i < count && items[i].value > 0.6f) i + 1 else -1
                        }
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            var over = at(down.position)
                            val swept = over > 0
                            // Beside what there is: closes it, as anywhere else on the screen does.
                            val beside = over < 0
                            if (over >= 0) {
                                down.consume()
                                presses[over].down()
                                if (swept) UiHaptics.perform(view, UiHaptics.Kind.TICK)
                            }
                            var lifted = false
                            while (true) {
                                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                // Not a finger lifting but one taken away, by the back gesture say.
                                if (change.isConsumed) break
                                if (over >= 0 || swept) change.consume()
                                if (!change.pressed) {
                                    lifted = true
                                    break
                                }
                                // Back on the button is a change of mind, and off all of the actions.
                                val now = at(change.position).let { if (swept && it == 0) -1 else it }
                                if (swept && now != over) {
                                    if (over > 0) presses[over].up()
                                    over = now
                                    if (over > 0) {
                                        presses[over].down()
                                        UiHaptics.perform(view, UiHaptics.Kind.TICK)
                                    }
                                } else if (!swept && over == 0 && now != 0) {
                                    presses[0].up()
                                    over = -1
                                }
                            }
                            if (over >= 0) presses[over].up()
                            if (!lifted) return@awaitEachGesture
                            when {
                                over == 0 -> {
                                    UiHaptics.perform(view, UiHaptics.Kind.TAP)
                                    turn(!open)
                                }
                                over > 0 && open -> {
                                    UiHaptics.perform(view, UiHaptics.Kind.CONFIRM)
                                    actions[over - 1].run()
                                    scope.launch {
                                        delay(160)
                                        turn(false)
                                    }
                                }
                                beside && open -> turn(false)
                            }
                        }
                    }
            )
            // For a screen reader, which presses what it has found and not a place on the screen.
            if (open) {
                actions.forEachIndexed { i, action ->
                    Box(Modifier.align(Alignment.BottomEnd)
                        .padding(end = EndInset, bottom = ControlMargin + (64f + i * 60f * fit).dp)
                        .size(56.dp * fit)
                        .semantics {
                            contentDescription = words[i]
                            role = Role.Button
                            onClick { action.run(); turn(false); true }
                        })
                }
            }
            Box(Modifier.align(Alignment.BottomEnd)
                .padding(end = EndInset, bottom = ControlMargin)
                .size(56.dp)
                .semantics {
                    contentDescription = if (open) "Close quick menu" else "Quick menu"
                    role = Role.Button
                    onClick { turn(!open); true }
                })
        }
    }
}

/** The quick menu's distance from the screen's end edge. */
private val EndInset = 12.dp

/** Where the quick menu's button and actions are, while they come out and while they are pressed. */
private class MenuGeometry(
    private val count: Int,
    private val presses: List<GlassPress>,
    private val button: Animatable<Float, *>,
    private val items: List<Animatable<Float, *>>
) {
    /** In dp. [middle] is up from the bottom of the button, and so negative. */
    class Spot(val middle: Float, val width: Float, val height: Float, val corner: Float)

    /** The button first, then the actions from the bottom up. A pressed one takes room from those next to it. */
    fun place(open: Boolean, fit: Float, label: (Int) -> Float): List<Spot> {
        val gain = 56f * GlassPress.Growth
        fun below(j: Int) = j > 1 || (j == 1 && open)
        fun above(j: Int) = j + 1 <= count && (j > 0 || open)
        fun share(j: Int): Float {
            val sides = (if (below(j) && j > 0) 1 else 0) + (if (above(j)) 1 else 0)
            return if (sides > 0) gain / sides else 0f
        }
        fun taller(j: Int): Float = presses[j].grown * gain -
            (if (j > 0 && below(j)) presses[j - 1].shove * share(j - 1) else 0f) -
            (if (above(j)) presses[j + 1].shove * share(j + 1) else 0f)
        fun gap(j: Int): Float = if (j > count || !above(j)) 0f else
            -(presses[j].grown - presses[j].shove) * share(j) -
                (presses[j + 1].grown - presses[j + 1].shove) * share(j + 1)

        val spots = ArrayList<Spot>(count + 1)
        val opened = button.value
        val high = 56f + taller(0)
        spots += Spot(-high / 2f, 56f * (1f + GlassPress.Growth * presses[0].grown), high,
            lerp(lerp(18f, 28f, opened), 16f, presses[0].squish))
        var floor = -56f - taller(0) - 8f - gap(0)
        for (i in 0 until count) {
            val press = presses[i + 1]
            val tall = (56f * fit + taller(i + 1)).coerceAtLeast(0f)
            val rest = floor - tall
            floor = rest - (4f * fit + gap(i + 1))
            val e = items[i].value
            val top = -56f + e.coerceAtLeast(0f) * (rest + 56f)
            val full = 22f + 20f + 12f + label(i) + 22f
            val width = lerp(56f, full, ((e - 0.6f) / 0.4f).coerceIn(0f, 1f)) *
                (1f + GlassPress.Growth * press.grown)
            spots += Spot(top + tall / 2f, width, tall, lerp(28f * fit, 16f * fit, press.squish))
        }
        return spots
    }
}
