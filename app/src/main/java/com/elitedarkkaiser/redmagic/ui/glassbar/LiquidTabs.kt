package com.elitedarkkaiser.redmagic.ui.glassbar

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.fastRoundToInt
import androidx.compose.ui.util.lerp
import com.elitedarkkaiser.redmagic.ui.MotionPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

private val TabIconSize = 19.sp

/** Taller than the icons are: it is narrow, and would look small beside them. */
private val TabMarkHeight = 25.sp
private val TabLabelStyle = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium)

/** Between an open tab's icon and its name, and how far the name slides in from. */
private val TabNameGap = 7.dp
private val TabNameSlide = 12.dp

/** The least a closed tab is left with when another is open. */
private val ClosedTabMinWidth = 44.dp

/** How much lower the pill gets for each dp it is stretched past its own width. */
private const val PillThinning = 0.12f
private val PillMinHeight = 32.dp

/** A finger that rests on a tab this long has picked it, without having to come up first. */
private const val HOLD_MS = 200L

/**
 * How long a finger sliding along the row is over a tab before the screen changes to it. The pill
 * goes at once. Without the wait, a quick slide from one end to the other would build and show
 * every screen on the way.
 */
private const val DWELL_MS = 90L

/** Over how many tabs' width of a slide the pill gets its middle under the finger. */
private const val MakeUp = 1.5f

/** How far above or below the bar a sliding finger still counts as being on it. */
private val SlideReach = 40.dp

/** How far a tab falls on its way out, past the bottom of the bar it is on. */
private val TabFall = 70.dp

/**
 * Which tab is picked, as something that moves.
 *
 * The picked tab opens up to show its name and the others close to their icons ([open]). The pill
 * behind it is not slid across: its two ends go separately, the leading one on a quick spring and
 * the trailing one on a slow one, so it stretches toward the new tab like a drop and draws itself
 * in again. And the icon arrived at makes a small move of its own.
 *
 * The ends are kept as tab positions and not as pixels, so the same motion serves a bar of any
 * width. Read in layout and draw blocks only.
 */
@Stable
internal class LiquidSelection(
    val count: Int,
    /** The tab whose screen is showing. */
    val current: () -> Int,
    private val scope: CoroutineScope,
    /** Motion is switched off: everything goes straight to its place. */
    private val still: () -> Boolean
) {
    private val initial = current()
    private val start = Animatable(initial.toFloat(), REST)
    private val end = Animatable(initial.toFloat(), REST)
    private val opened = List(count) { Animatable(if (it == initial) 1f else 0f, REST) }
    private val hops = List(count) { Animatable(0f, 0.05f) }
    private val squashes = List(count) { Animatable(0f, REST) }
    private val tilts = List(count) { Animatable(0f, 0.1f) }
    private var kick: Job? = null

    /** The tab picked. Under a sliding finger it is a moment ahead of [current]. */
    var picked by mutableIntStateOf(initial)
        private set

    /** A sliding finger has [picked] a tab whose screen has still to be opened. */
    var ahead = false

    /** The pill is under a finger, on a tab or between two, and not at rest on [picked]. */
    private var following = false

    val pillStart: Float get() = start.value
    val pillEnd: Float get() = end.value

    /** How far tab [index] is open: 1 with its name showing, 0 down to its icon. */
    fun open(index: Int): Float = opened[index].value.coerceAtLeast(0f)

    /** An icon's own move: up in dp, wider and lower, and round in degrees. */
    fun hop(index: Int): Float = hops[index].value
    fun squash(index: Int): Float = squashes[index].value
    fun tilt(index: Int): Float = tilts[index].value

    fun select(index: Int) {
        if (index == picked && !following) return
        val from = picked
        picked = index
        following = false
        kick?.cancel()
        val to = index.toFloat()
        if (still()) {
            scope.launch {
                start.snapTo(to)
                end.snapTo(to)
                opened.forEachIndexed { i, tab -> tab.snapTo(if (i == index) 1f else 0f) }
            }
            return
        }
        opened.forEachIndexed { i, tab ->
            scope.launch { tab.animateTo(if (i == index) 1f else 0f, OpenSpring) }
        }
        val onward = to > (start.value + end.value) / 2f
        scope.launch { start.animateTo(to, if (onward) TrailSpring else LeadSpring) }
        scope.launch { end.animateTo(to, if (onward) LeadSpring else TrailSpring) }
        if (index != from) kick = scope.launch {
            delay(ARRIVE_MS)
            move(index)
        }
    }

    /**
     * A finger has the pill at [position], a tab's or one between two, and [index] is the tab it is
     * nearest to. The tabs open and close as it passes them. The end in front keeps up with the
     * finger and the one behind trails a little, so that the pill stretches with the finger's speed.
     */
    fun follow(position: Float, index: Int) {
        following = true
        val arrived = index != picked
        picked = index
        if (still()) {
            scope.launch {
                start.snapTo(position)
                end.snapTo(position)
                opened.forEachIndexed { i, tab -> tab.snapTo(shareAt(position, i)) }
            }
            return
        }
        val onward = position > (start.value + end.value) / 2f
        scope.launch { start.animateTo(position, if (onward) DragTrailSpring else DragSpring) }
        scope.launch { end.animateTo(position, if (onward) DragSpring else DragTrailSpring) }
        opened.forEachIndexed { i, tab ->
            scope.launch { tab.animateTo(shareAt(position, i), DragSpring) }
        }
        if (arrived) {
            kick?.cancel()
            move(index)
        }
    }

    private fun shareAt(position: Float, index: Int): Float = (1f - abs(index - position)).coerceIn(0f, 1f)

    /** Home hops, Hardware pulses, Software rocks, RedMagic OS pulses and Settings turns. */
    private fun move(index: Int) {
        fun go(on: Animatable<Float, AnimationVector1D>, damping: Float, stiffness: Float, speed: Float) {
            // On its own, and not a part of [kick]: cut short, an icon would stay as it was caught.
            scope.launch { on.animateTo(0f, spring(damping, stiffness, REST), speed) }
        }
        // Last, wherever that is: RedMagic OS is not always there.
        if (index == tilts.lastIndex) return go(tilts[index], 0.3f, 260f, 900f)
        when (index) {
            0 -> {
                go(hops[0], 0.38f, 420f, -190f)
                go(squashes[0], 0.36f, 420f, -5f)
            }
            2 -> {
                go(tilts[2], 0.3f, 260f, 420f)
                go(hops[2], 0.38f, 420f, -90f)
            }
            else -> go(squashes[index], 0.36f, 420f, 9f)
        }
    }

    private companion object {
        const val REST = 0.001f

        /** How long after it is picked a tab's icon makes its move: about when the pill gets there. */
        const val ARRIVE_MS = 90L

        val LeadSpring = spring(0.72f, 520f, REST)
        val TrailSpring = spring(0.74f, 190f, REST)
        val OpenSpring = spring(0.68f, 330f, REST)
        val DragSpring = spring(1f, 2400f, REST)
        val DragTrailSpring = spring(1f, 1200f, REST)
    }
}

/** A [LiquidSelection] kept on whatever [current] says, except while a finger is ahead of it. */
@Composable
internal fun rememberLiquidSelection(count: Int, current: () -> Int): LiquidSelection {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val latest by rememberUpdatedState(current)
    val selection = remember(count, scope) {
        LiquidSelection(count, { latest() }, scope) { MotionPrefs.effective(context) == MotionPrefs.Preset.OFF }
    }
    LaunchedEffect(selection) {
        snapshotFlow { latest() }.collect { if (!selection.ahead && it != selection.picked) selection.select(it) }
    }
    return selection
}

/**
 * The bar on its way out as the content scrolls down, and back in as it scrolls up.
 *
 * The tabs drop away one after another, the farthest from the picked one first, and the bar goes
 * after them. The picked tab is the last to leave and the first back. Nothing is left on screen,
 * so nothing is left to press, and the scroll back up is what returns the bar.
 */
@Stable
internal class BarCascade(
    /** Everything that drops: the tabs, and Settings after the last of them. */
    private val count: Int,
    /** 0 out on the screen, 1 gone. */
    val progress: () -> Float,
    /** The tab the screen is on, or a place between two while that is changing. */
    private val here: () -> Float
) {
    private val fraction: Float get() = progress().coerceIn(0f, 1f)

    /**
     * Too far gone for a press to be meant for it. This and [gone] are states of their own, so
     * what reads them is told when they flip and not on every frame in between.
     */
    val asleep: Boolean by derivedStateOf { progress() > 0.35f }

    /** Off the screen altogether, and not drawn. */
    val gone: Boolean by derivedStateOf { progress() > 0.998f }

    /** How far tab [index] has fallen, 0 to 1. */
    fun fallen(index: Int): Float {
        val at = fraction
        if (at == 0f) return 0f
        val from = here()
        // How many go before it: those farther away, and of two as far the first in the row. Not
        // a count but a sum of parts, so that it turns over smoothly while [here] is moving.
        val mine = abs(index - from) - index * 0.1f
        var turn = 0f
        for (other in 0 until count) {
            if (other != index) {
                turn += ((abs(other - from) - other * 0.1f - mine) * 5f + 0.5f).coerceIn(0f, 1f)
            }
        }
        return smoothstep(0.02f + 0.11f * turn, 0.42f + 0.11f * turn, at)
    }

    fun Density.fall(index: Int): Float = TabFall.toPx() * fallen(index)

    fun shown(index: Int): Float = 1f - smoothstep(0.35f, 0.95f, fallen(index))

    /** How far the bar itself has gone down, after its tabs. */
    val sunk: Float get() = smoothstep(0.35f, 1f, fraction)
}

/**
 * Moves what it is on down by [by] px, and leaves it off the screen once [gone].
 *
 * Placed there and not slid by a layer: glass finds out what is behind it when it is placed, and
 * slid by a layer it would go on showing what was behind it where it started.
 */
internal fun Modifier.lowered(gone: () -> Boolean, by: Density.() -> Float): Modifier =
    layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        layout(placeable.width, placeable.height) {
            if (!gone()) placeable.place(0, by().fastRoundToInt())
        }
    }

/**
 * Where the tabs and the pill are on a bar [width] px wide: all of it follows from how far each
 * tab is open. With one of them fully open the rest share what it leaves equally, with none they
 * are all the same, and in between it is a blend of those, so the row always fills the bar exactly.
 */
internal class TabGeometry(
    private val width: Float,
    private val padding: Float,
    minClosed: Float,
    wanted: FloatArray
) {
    private val count = wanted.size
    private val room = (width - padding * 2f).coerceAtLeast(0f)
    private val even = room / count
    private val openWidths = FloatArray(count) {
        wanted[it].coerceAtMost(room - minClosed * (count - 1)).coerceAtLeast(even)
    }

    fun openWidth(index: Int): Float = openWidths[index]

    /** The start of tab [index] while tab [open] is the open one. */
    private fun startWith(open: Int, index: Int): Float {
        val closed = closedWith(open)
        return padding + closed * index + if (index > open) openWidths[open] - closed else 0f
    }

    private fun closedWith(open: Int): Float =
        if (count == 1) room else (room - openWidths[open]) / (count - 1)

    private inline fun blend(selection: LiquidSelection, rest: Float, of: (Int) -> Float): Float {
        var sum = 0f
        var value = 0f
        for (tab in 0 until count) {
            val share = selection.open(tab)
            sum += share
            value += share * of(tab)
        }
        // Springs pass their ends: the shares then come to a little over 1, or under.
        return if (sum > 1f) value / sum else value + (1f - sum) * rest
    }

    fun start(selection: LiquidSelection, index: Int): Float =
        blend(selection, padding + even * index) { startWith(it, index) }

    fun width(selection: LiquidSelection, index: Int): Float =
        blend(selection, even) { if (it == index) openWidths[it] else closedWith(it) }

    /** An end of the pill, which goes from one open tab's end to the next one's. */
    private inline fun edge(position: Float, of: (Int) -> Float): Float {
        if (count == 1) return of(0)
        val low = position.toInt().coerceIn(0, count - 2)
        return lerp(of(low), of(low + 1), position - low)
    }

    fun pillStart(selection: LiquidSelection): Float =
        edge(selection.pillStart) { startWith(it, it) }.coerceAtLeast(padding / 2f)

    fun pillEnd(selection: LiquidSelection): Float =
        edge(selection.pillEnd) { startWith(it, it) + openWidths[it] }.coerceAtMost(width - padding / 2f)

    /** The pill's height: [rest] px, and thinner the more it is stretched. */
    fun pillHeight(selection: LiquidSelection, rest: Float, least: Float): Float =
        (rest - overhang(selection) * PillThinning).coerceAtLeast(least)

    /** How far the pill is longer than any tab, in px. */
    private fun overhang(selection: LiquidSelection): Float =
        (pillEnd(selection) - pillStart(selection) - openWidths.max()).coerceAtLeast(0f)

    /** The same, as a part of a closed tab's width. */
    fun stretch(selection: LiquidSelection): Float = overhang(selection) / closedWith(0).coerceAtLeast(1f)

    /** The tab at [x] px from the row's start, with tab [open] the open one and nothing moving. */
    fun tabAt(x: Float, open: Int): Int {
        for (index in 0 until count - 1) if (x < startWith(open, index + 1)) return index
        return count - 1
    }

    /** Where between the tabs the pill is with its middle at [x] px: 1.5 is half way from 1 to 2. */
    fun positionAt(x: Float): Float {
        fun middle(tab: Int) = startWith(tab, tab) + openWidths[tab] / 2f
        if (x <= middle(0)) return 0f
        for (tab in 1 until count) {
            val to = middle(tab)
            if (x < to) {
                val from = middle(tab - 1)
                return tab - 1 + (x - from) / (to - from).coerceAtLeast(1f)
            }
        }
        return (count - 1).toFloat()
    }

    /** The middle of the last tab, or else of the first, while the one beside it is open. */
    fun endMiddle(last: Boolean): Float {
        if (count == 1) return width / 2f
        val open = if (last) count - 2 else 1
        return startWith(open, if (last) count - 1 else 0) + closedWith(open) / 2f
    }

    /** About how far apart two tabs are, in px. */
    val pitch: Float get() = even
}

/** How wide each of [tabs] is when open: its icon, its name, and [padding] on both sides. */
@Composable
internal fun rememberOpenTabWidths(tabs: List<GlassBottomBarTab>, padding: Dp): FloatArray {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val labels = tabs.map { it.label }
    return remember(labels, padding, density, measurer) {
        with(density) {
            val around = padding.toPx() * 2f + TabIconSize.toPx() * IconSlack + TabNameGap.toPx()
            FloatArray(labels.size) { around + measurer.measure(labels[it], TabLabelStyle).size.width }
        }
    }
}

/** A glyph is up to this much wider than its font size: the widest of these icons is. */
private const val IconSlack = 1.25f

internal fun Density.tabGeometry(width: Int, padding: Dp, openWidths: FloatArray) =
    TabGeometry(width.toFloat(), padding.toPx(), ClosedTabMinWidth.toPx(), openWidths)

internal fun Density.pillHeight(geometry: TabGeometry, selection: LiquidSelection, rest: Dp): Float =
    geometry.pillHeight(selection, rest.toPx(), PillMinHeight.toPx())

/**
 * Lets a finger drag the pill along the row and pick each tab it comes to, instead of having to
 * come up and press again. It starts once the finger has moved sideways, or has rested on a tab
 * for a moment. Anything shorter is left to be the tab's own press.
 *
 * The pill keeps its middle under the finger. It rarely starts there, so what it is off by at
 * first is made up over the finger's first way, and nothing jumps.
 */
private suspend fun PointerInputScope.slideAlongTabs(
    selection: LiquidSelection,
    openWidths: FloatArray,
    padding: Dp,
    isLtr: Boolean,
    scope: CoroutineScope,
    onPick: (Int) -> Unit,
    onFinger: (Float?) -> Unit
) = awaitEachGesture {
    // Seen on the way down to the tabs, and so before their own presses are.
    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
    val row = tabGeometry(size.width, padding, openWidths)
    fun along(x: Float) = if (isLtr) x else size.width - x
    var at = down.position
    val from = along(at.x)
    val pressed = row.tabAt(from, selection.picked)
    val off = row.positionAt(from) - pressed
    var over = selection.picked
    var opening: Job? = null
    var lifted = false
    // None for a finger that has already rested on its tab.
    var dwell = DWELL_MS
    if (pressed == over) onFinger(at.x)
    try {
        // Until it is a slide.
        var time = down.uptimeMillis
        while (true) {
            val left = HOLD_MS - (time - down.uptimeMillis)
            val event = if (left > 0L) {
                withTimeoutOrNull(left) { awaitPointerEvent(PointerEventPass.Initial) }
            } else {
                null
            }
            if (event == null) {
                dwell = 0L
                break
            }
            val change = event.changes.firstOrNull { it.id == down.id }
            if (change == null || !change.pressed || change.isConsumed) return@awaitEachGesture
            at = change.position
            time = change.uptimeMillis
            val moved = at - down.position
            if (maxOf(abs(moved.x), abs(moved.y)) > viewConfiguration.touchSlop) {
                if (abs(moved.y) > abs(moved.x)) return@awaitEachGesture
                // The tab it started on is not to have been pressed as well.
                change.consume()
                break
            }
        }
        var started = false
        while (true) {
            if (at.y in -SlideReach.toPx()..size.height + SlideReach.toPx()) {
                onFinger(at.x)
                val x = along(at.x)
                // All of it by the end tab's icon, or a short way there would stop short of it.
                val way = abs(row.endMiddle(x > from) - from).coerceIn(1f, row.pitch * MakeUp)
                val made = (abs(x - from) / way).coerceAtMost(1f)
                val position = (row.positionAt(x) - off * (1f - made)).coerceIn(0f, selection.count - 1f)
                val tab = when {
                    // The pill goes to the tab the finger came down on as it does for a press.
                    !started -> pressed
                    // A little past half way, so that a finger resting there does not flicker.
                    abs(position - over) > 0.58f -> position.fastRoundToInt()
                    else -> over
                }
                val changed = tab != over
                over = tab
                if (changed) selection.ahead = tab != selection.current()
                if (started) selection.follow(position, tab) else selection.select(tab)
                started = true
                if (changed) {
                    opening?.cancel()
                    val wait = dwell
                    opening = if (!selection.ahead) null else scope.launch {
                        delay(wait)
                        selection.ahead = false
                        onPick(tab)
                    }
                }
            }
            dwell = DWELL_MS
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            // Taken over by the system, a gesture ends with a finger that is up and consumed.
            lifted = !change.pressed && !change.isConsumed
            change.consume()
            if (!change.pressed) break
            at = change.position
        }
    } finally {
        onFinger(null)
        opening?.cancel()
        // Only what this finger picked and has not opened yet: what it opened is open, and the
        // screen may since have been changed by something else.
        if (selection.ahead) {
            selection.ahead = false
            if (lifted) onPick(over)
        }
        // Down onto its tab from wherever the finger left it.
        selection.select(selection.current())
    }
}

/** A logo as a tab's icon, in the tab's own colour like the others. */
@Composable
private fun TabMark(mark: RedMagicMark, color: () -> Color) {
    val high = with(LocalDensity.current) { TabMarkHeight.toDp() }
    Box(
        Modifier
            .size(high * (RedMagicMark.WIDTH / RedMagicMark.HEIGHT), high)
            .drawBehind {
                scale(size.height / RedMagicMark.HEIGHT, Offset.Zero) { drawPath(mark.path, color()) }
            }
    )
}

/**
 * The tabs themselves, laid out by hand since every one of them changes width as another is
 * picked: an icon each, and the open one's name beside it.
 */
@Composable
internal fun LiquidTabRow(
    tabs: List<GlassBottomBarTab>,
    selection: LiquidSelection,
    openWidths: FloatArray,
    /** The space before the first tab and after the last. */
    padding: Dp,
    /** Read as it is drawn, for the tab at an index. */
    color: (Int) -> Color,
    modifier: Modifier = Modifier,
    /** Null for a copy of the row that something else is moving. */
    cascade: BarCascade? = null,
    /** Null for a row that is only seen, and is neither pressed nor read out. */
    onClick: ((Int) -> Unit)? = null,
    /** Told where a finger is that has the pill or is sliding along the row, and null once it ends. */
    onFinger: (Float?) -> Unit = {},
    /** The pill, for a bar with no glass one laid over it. */
    pill: Color? = null,
    pillHeight: Dp = 48.dp,
    scale: () -> Float = { 1f }
) {
    val pressable = onClick != null && cascade?.asleep != true
    val glyphs = faSolid()
    val slideScope = rememberCoroutineScope()
    val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
    val pick by rememberUpdatedState(onClick)
    val finger by rememberUpdatedState(onFinger)
    val presses = List(tabs.size) { index ->
        val interaction = remember(index) { MutableInteractionSource() }
        val pressed by interaction.collectIsPressedAsState()
        interaction to animateFloatAsState(
            targetValue = if (pressed) 0.9f else 1f,
            animationSpec = spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium),
            label = "tabPress"
        )
    }
    Layout(
        modifier = modifier.then(
            if (pill == null) Modifier else Modifier.drawBehind {
                val shown = cascade?.shown(selection.picked) ?: 1f
                if (shown <= 0f) return@drawBehind
                val geometry = tabGeometry(size.width.toInt(), padding, openWidths)
                val from = geometry.pillStart(selection)
                val to = geometry.pillEnd(selection)
                val high = pillHeight(geometry, selection, pillHeight)
                val fall = cascade?.run { fall(selection.picked) } ?: 0f
                drawRoundRect(
                    color = pill,
                    topLeft = Offset(
                        if (layoutDirection == LayoutDirection.Ltr) from else size.width - to,
                        (size.height - high) / 2f + fall
                    ),
                    size = Size((to - from).coerceAtLeast(0f), high),
                    cornerRadius = CornerRadius(high / 2f),
                    alpha = shown
                )
            }
        ).then(
            if (!pressable) Modifier else Modifier.pointerInput(selection, openWidths, padding, isLtr) {
                slideAlongTabs(selection, openWidths, padding, isLtr, slideScope, { pick?.invoke(it) }, { finger(it) })
            }
        ),
        content = {
            tabs.forEachIndexed { index, tab ->
                Box(
                    if (pressable) {
                        Modifier
                            .semantics {
                                selected = selection.picked == index
                                contentDescription = tab.label
                            }
                            .clickable(
                                interactionSource = presses[index].first,
                                // The pill and the icon are the answer to a press.
                                indication = null,
                                role = Role.Tab,
                                onClick = { onClick(index) }
                            )
                    } else {
                        Modifier
                    }
                )
            }
            tabs.forEachIndexed { index, tab ->
                if (tab.mark != null) {
                    TabMark(tab.mark) { color(index) }
                } else BasicText(
                    text = tab.glyph,
                    modifier = Modifier.clearAndSetSemantics {},
                    style = TextStyle(fontSize = TabIconSize, lineHeight = TabIconSize, fontFamily = glyphs),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Visible,
                    color = ColorProducer { color(index) }
                )
            }
            tabs.forEachIndexed { index, tab ->
                BasicText(
                    text = tab.label,
                    modifier = Modifier.clearAndSetSemantics {},
                    style = TabLabelStyle,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    color = ColorProducer { color(index) }
                )
            }
        }
    ) { measurables, constraints ->
        val count = tabs.size
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val geometry = tabGeometry(width, padding, openWidths)
        val hits = List(count) {
            measurables[it].measure(
                Constraints.fixed(geometry.width(selection, it).fastRoundToInt().coerceAtLeast(0), height)
            )
        }
        val icons = List(count) { measurables[count + it].measure(Constraints()) }
        val gap = TabNameGap.toPx()
        val names = List(count) {
            val room = geometry.openWidth(it) - icons[it].width - gap - NameInset.toPx() * 2f
            measurables[count * 2 + it].measure(
                Constraints(maxWidth = room.fastRoundToInt().coerceAtLeast(0))
            )
        }
        layout(width, height) {
            if (cascade?.gone == true) return@layout
            for (index in 0 until count) {
                val open = selection.open(index).coerceAtMost(1f)
                val from = geometry.start(selection, index)
                val middle = from + geometry.width(selection, index) / 2f
                val icon = icons[index]
                val name = names[index]
                hits[index].placeRelative(from.fastRoundToInt(), 0)
                // Closed, the icon is in the middle. Open, the icon and the name are, together.
                val iconStart = middle - icon.width / 2f - (gap + name.width) / 2f * open
                // Each piece is scaled about its own middle, so it is moved as well, away from the
                // tab's: the two then grow as one, and not into each other.
                val towardEnd = if (layoutDirection == LayoutDirection.Ltr) 1f else -1f
                icon.placeRelativeWithLayer(iconStart.fastRoundToInt(), (height - icon.height) / 2) {
                    val press = scale() * presses[index].second.value
                    val size = press * (1f + 0.06f * open)
                    translationX = (iconStart + icon.width / 2f - middle) * (press - 1f) * towardEnd
                    val squash = selection.squash(index)
                    scaleX = size * (1f + squash)
                    scaleY = size * (1f - squash)
                    rotationZ = selection.tilt(index)
                    translationY = selection.hop(index).dp.toPx() + (cascade?.run { fall(index) } ?: 0f)
                    alpha = cascade?.shown(index) ?: 1f
                    // Faded piece by piece: through a buffer it would be cut to its own bounds.
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                }
                if (open > NAME_FROM) {
                    val nameStart = iconStart + icon.width + gap - TabNameSlide.toPx() * (1f - open)
                    name.placeRelativeWithLayer(nameStart.fastRoundToInt(), (height - name.height) / 2) {
                        val size = scale() * presses[index].second.value
                        scaleX = size
                        scaleY = size
                        translationX = (nameStart + name.width / 2f - middle) * (size - 1f) * towardEnd
                        translationY = cascade?.run { fall(index) } ?: 0f
                        alpha = (open - NAME_FROM) / (1f - NAME_FROM) * (cascade?.shown(index) ?: 1f)
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                    }
                }
            }
        }
    }
}

/** A tab's name starts to show once the tab is this far open. */
private const val NAME_FROM = 0.45f

/** The least space kept clear at each end of an open tab that has had to give some up. */
private val NameInset = 8.dp
