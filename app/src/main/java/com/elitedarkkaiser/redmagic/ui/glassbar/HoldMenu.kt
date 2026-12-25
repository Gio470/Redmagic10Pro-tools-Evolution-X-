package com.elitedarkkaiser.redmagic.ui.glassbar

// Press and hold a card, slide to an action, let go. The arc, its springs and its reach come from
// MaterialGlass's radial menu, modified for Redmagic Tools: https://github.com/Rahkeen/MaterialGlass
// Copyright (c) 2026 Rikin Marfatia. MIT License: see assets/MATERIAL_GLASS_LICENSE.txt.

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.fastRoundToInt
import androidx.compose.ui.util.lerp
import com.elitedarkkaiser.redmagic.ui.GlassPrefs
import com.elitedarkkaiser.redmagic.ui.UiHaptics
import com.kyant.backdrop.Backdrop
import java.util.WeakHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sign
import kotlin.math.sin

/** One thing a held card offers. */
class HoldAction(val label: String, val glyph: String, val run: () -> Unit)

/** The most actions a held card can have: each is a piece of the one surface of glass. */
private const val MaxActions = 4

/** How far the actions stand from the finger, and how large they are, in dp. */
private const val Reach = 88f
private const val ActionSize = 56f

/** The angle from one action to the next, and how far the arc leans in from the screen's sides. */
private const val StepDegrees = 42f
private const val LeanDegrees = 55f

/** An action is picked within this of its middle, and let go of beyond that, in dp. */
private const val PickWithin = 40f
private const val DropBeyond = 58f

/**
 * The menu a held card opens. It has no touch of its own: the card has the finger, and passes on
 * where it goes ([HoldGesture]).
 */
@Stable
internal class HoldMenu(private val scope: CoroutineScope, private val still: () -> Boolean) {
    var actions by mutableStateOf<List<HoldAction>>(emptyList())
        private set

    /** The action under the finger, or -1. */
    var picked by mutableIntStateOf(-1)
        private set

    /** Taking the finger. False from the moment it lifts, while the menu is still leaving. */
    var open by mutableStateOf(false)
        private set

    /** There is something of it to draw. */
    var showing by mutableStateOf(false)
        private set

    /** Where the finger went down, the middle of the arc, and where each action rests, in px. */
    var finger by mutableStateOf(Offset.Zero)
        private set
    var middle by mutableStateOf(Offset.Zero)
        private set
    var rests: List<Offset> = emptyList()
        private set

    /** Which way round the arc goes: the first action is always the one at the left. */
    var turning = 1f
        private set

    /** The held card, drawn again over the dimmed page, and where it is. */
    var cardAt = Offset.Zero
        private set
    var cardSize = IntSize.Zero
        private set

    val lift = Animatable(0f, 0.001f)
    val spot = Animatable(0f, 0.001f)
    val leave = Animatable(0f, 0.001f)
    val out = List(MaxActions) { Animatable(0f, 0.001f) }
    val grown = List(MaxActions) { Animatable(0f, 0.001f) }
    val swing = List(MaxActions) { Animatable(0f, 0.001f) }

    // Set by the layer that draws this.
    var size = IntSize.Zero
    var topInset = 0
    var density = Density(1f)
    var direction = LayoutDirection.Ltr
    var host: View? = null
    var card: GraphicsLayer? = null
    var onOpen: () -> Unit = {}
    var onClose: () -> Unit = {}

    private var run: Job? = null

    /** Opens round [rawX], [rawY] on the screen, over [view]. False if it cannot. */
    fun open(view: View, rawX: Float, rawY: Float, offered: List<HoldAction>): Boolean {
        val host = host ?: return false
        if (open || offered.size < 2 || size.width == 0) return false
        val origin = IntArray(2).also { host.getLocationOnScreen(it) }
        val at = Offset(rawX - origin[0], rawY - origin[1])
        actions = offered.take(MaxActions)
        picked = -1
        finger = at
        arrange(at)

        // From its parent's place, since the card itself is scaled down a little under the finger.
        val parent = view.parent as? View ?: return false
        val from = IntArray(2).also { parent.getLocationOnScreen(it) }
        cardAt = Offset(
            from[0] - origin[0] + view.left - parent.scrollX.toFloat(),
            from[1] - origin[1] + view.top - parent.scrollY.toFloat()
        )
        cardSize = IntSize(view.width, view.height)
        val drawn = card?.let { layer ->
            runCatching {
                layer.record(density, direction, cardSize) { view.draw(drawContext.canvas.nativeCanvas) }
            }.isSuccess
        } ?: false
        if (!drawn) cardSize = IntSize.Zero

        open = true
        showing = true
        onOpen()
        run?.cancel()
        run = scope.launch {
            leave.snapTo(0f)
            spot.snapTo(0f)
            repeat(MaxActions) {
                out[it].snapTo(0f)
                grown[it].snapTo(0f)
                swing[it].snapTo(0f)
            }
            launch { lift.go(1f, spring(0.75f, 400f, 0.001f), still()) }
            launch { spot.go(1f, spring(0.75f, 400f, 0.001f), still()) }
            actions.indices.forEach { i ->
                launch {
                    if (!still()) delay(i * 30L)
                    out[i].go(1f, spring(0.8f, 200f, 0.001f), still())
                }
            }
        }
        return true
    }

    /** Lays the actions out on an arc over the finger, or under it near the top of the screen. */
    private fun arrange(at: Offset) = with(density) {
        val count = actions.size
        val lean = (0.5f - (at.x / size.width).coerceIn(0f, 1f)) * 2f * LeanDegrees
        val up = at.y - 128.dp.toPx() >= topInset + 10.dp.toPx()
        val centre = if (up) -90f + lean else 90f - lean
        turning = if (up) 1f else -1f
        val reach = Reach.dp.toPx()
        val raw = List(count) { i ->
            val angle = (centre + turning * (i - (count - 1) / 2f) * StepDegrees) * PI.toFloat() / 180f
            Offset(at.x + reach * cos(angle), at.y + reach * sin(angle))
        }
        val margin = 40.dp.toPx()
        val left = raw.minOf { it.x }
        val right = raw.maxOf { it.x }
        val shift = when {
            left < margin -> margin - left
            right > size.width - margin -> size.width - margin - right
            else -> 0f
        }
        middle = Offset(at.x + shift, at.y)
        rests = raw.map { Offset(it.x + shift, it.y) }
    }

    fun move(rawX: Float, rawY: Float) {
        val host = host ?: return
        if (!open) return
        val origin = IntArray(2).also { host.getLocationOnScreen(it) }
        val x = rawX - origin[0]
        val y = rawY - origin[1]
        fun away(i: Int) = hypot(x - rests[i].x, y - rests[i].y) / density.density
        var now = picked
        if (now >= 0 && away(now) > DropBeyond) now = -1
        val nearest = rests.indices.minByOrNull { away(it) } ?: return
        if (away(nearest) < PickWithin && nearest != now && (now < 0 || away(nearest) < away(now))) now = nearest
        if (now == picked) return
        picked = now
        if (now >= 0) UiHaptics.perform(host, UiHaptics.Kind.TICK)
        actions.indices.forEach { i ->
            val to = if (i == now) 1f else 0f
            scope.launch { grown[i].go(to, spring(0.6f, 500f, 0.001f), still()) }
            scope.launch { swing[i].go(to, spring(0.5f, 180f, 0.001f), still()) }
        }
    }

    /** The finger has lifted: does what it was on, if [act], and closes. */
    fun close(act: Boolean) {
        if (!open) return
        open = false
        val chosen = actions.getOrNull(picked)?.takeIf { act }
        run?.cancel()
        run = scope.launch {
            val away = listOf(
                launch { leave.go(1f, spring(1f, 600f, 0.001f), still()) },
                launch { spot.go(0f, spring(1f, 600f, 0.001f), still()) },
                launch { lift.go(0f, spring(1f, 400f, 0.001f), still()) }
            )
            away.forEach { it.join() }
            showing = false
        }
        onClose()
        if (chosen != null) {
            UiHaptics.perform(host, UiHaptics.Kind.CONFIRM)
            chosen.run()
        }
    }

    companion object {
        private val menus = WeakHashMap<Activity, HoldMenu>()

        fun attach(activity: Activity, menu: HoldMenu) {
            menus[activity] = menu
        }

        fun detach(activity: Activity, menu: HoldMenu) {
            if (menus[activity] === menu) menus.remove(activity)
        }

        fun of(context: Context): HoldMenu? = context.activity()?.let { menus[it] }
    }
}

/** The Activity a context belongs to. */
internal fun Context.activity(): Activity? {
    var at: Context? = this
    while (at is ContextWrapper) {
        if (at is Activity) return at
        at = at.baseContext
    }
    return null
}

/** The menu, and the hand-over of the finger to it, for as long as this is composed. */
@Composable
internal fun rememberHoldMenu(collapse: BarCollapseState): HoldMenu {
    val scope = rememberCoroutineScope()
    val still = rememberStill()
    val view = LocalView.current
    val card = rememberGraphicsLayer()
    val menu = remember { HoldMenu(scope, still) }
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val top = WindowInsets.safeDrawing.getTop(density)
    // The bar gets out of the way, and comes back only if it was there.
    val barWasOut = remember { booleanArrayOf(false) }
    SideEffect {
        menu.density = density
        menu.direction = direction
        menu.host = view
        menu.card = card
        menu.topInset = top
        menu.onOpen = {
            barWasOut[0] = collapse.target < 0.5f
            if (barWasOut[0]) collapse.settle(collapsed = true)
        }
        menu.onClose = { if (barWasOut[0]) collapse.settle(collapsed = false) }
    }
    val activity = remember(view) { view.context.activity() }
    DisposableEffect(activity, menu) {
        if (activity != null) HoldMenu.attach(activity, menu)
        onDispose { if (activity != null) HoldMenu.detach(activity, menu) }
    }
    return menu
}

/**
 * The page dimmed, and the held card lifted off it. Drawn as a part of the page, so that the glass
 * over it shows it dimmed too.
 */
@Composable
internal fun HoldBackground(menu: HoldMenu) {
    Box(Modifier.fillMaxSize().onSizeChanged { menu.size = it })
    if (!menu.showing) return
    Canvas(Modifier.fillMaxSize()) {
        val lifted = menu.lift.value
        drawRect(Color.Black, alpha = 0.72f * lifted.coerceIn(0f, 1f))
        val card = menu.card
        val size = menu.cardSize
        if (card == null || size == IntSize.Zero) return@Canvas
        val at = menu.cardAt
        val by = lerp(1f, 1.08f, lifted)
        translate(at.x, at.y) {
            scale(by, by, Offset(size.width / 2f, size.height / 2f)) { drawLayer(card) }
        }
    }
}

/** The actions, in glass, and the name of the one under the finger. */
@Composable
internal fun HoldActions(
    menu: HoldMenu,
    colors: GlassBottomBarColors,
    backdrop: Backdrop?,
    effects: GlassPrefs.Effects
) {
    if (!menu.showing) return
    val ink = remember(colors) { DropColors(colors) }
    val glyphs = menu.actions.map { rememberGlyph(it.glyph, 23.sp) }
    val names = menu.actions.map { rememberLabel(it.label, 17.sp, FontWeight.Bold) }

    /** Action [i]'s middle, from the arc's, in px. The ones beside a picked one lean away from it. */
    fun Density.place(i: Int): Offset {
        val rest = menu.rests[i] - menu.middle
        var lean = 0f
        menu.actions.indices.forEach { k ->
            val apart = i - k
            val part = when (abs(apart)) { 1 -> 1f; 2 -> 0.5f; else -> 0f }
            lean += sign(apart.toFloat()) * menu.swing[k].value * part
        }
        val angle = menu.turning * lean * 6f * PI.toFloat() / 180f
        val to = Offset(
            rest.x * cos(angle) - rest.y * sin(angle),
            rest.x * sin(angle) + rest.y * cos(angle)
        )
        val from = menu.finger - menu.middle
        val e = menu.out[i].value
        return Offset(lerp(from.x, to.x, e), lerp(from.y, to.y, e))
    }

    /** How large action [i] is drawn, of its own size. */
    fun size(i: Int): Float {
        var squeeze = 0f
        menu.actions.indices.forEach { k ->
            val part = when (abs(i - k)) { 1 -> 1f; 2 -> 0.5f; else -> 0f }
            squeeze += menu.swing[k].value * part
        }
        val gone = menu.leave.value.coerceIn(0f, 1f)
        return travelScale(menu.out[i].value) * (1f - 0.06f * squeeze).coerceIn(0f, 1.1f) * (1f - gone)
    }

    val surface = 320.dp
    Box(
        Modifier
            .layout { measurable, constraints ->
                val placeable = measurable.measure(Constraints())
                layout(constraints.maxWidth, constraints.maxHeight) {
                    val at = menu.middle
                    placeable.place(
                        (at.x - placeable.width / 2f).fastRoundToInt(),
                        (at.y - placeable.height / 2f).fastRoundToInt()
                    )
                }
            }
            .size(surface)
            .meltingGlass(backdrop, effects, GlassEdge.Small) { size ->
                val middle = Offset(size.width / 2f, size.height / 2f)
                val gone = menu.leave.value.coerceIn(0f, 1f)
                buildList {
                    val spot = menu.spot.value.coerceAtLeast(0f) * 44.dp.toPx()
                    val from = middle + menu.finger - menu.middle
                    if (spot > 1f) {
                        add(GlassDrop(from.x, from.y, spot, spot, spot / 2f, ink.fill(0f).copy(alpha = 0.3f)))
                    }
                    menu.actions.indices.forEach { i ->
                        val at = middle + place(i)
                        val on = menu.grown[i].value
                        val wide = ActionSize * lerp(1f, 1.2f, on.coerceAtLeast(0f))
                        val scale = size(i)
                        if (scale > 0.01f) add(GlassDrop(
                            at.x, at.y, wide.dp.toPx() * scale, wide.dp.toPx() * scale,
                            lerp(wide / 2f, pressedCorner(wide), on.coerceIn(0f, 1f)).dp.toPx() * scale,
                            ink.fill(on), travelMerge(menu.out[i].value).dp.toPx() * (1f - gone)
                        ))
                    }
                }
            }
            .drawBehind {
                val middle = Offset(size.width / 2f, size.height / 2f)
                val gone = (1f - menu.leave.value / 0.6f).coerceIn(0f, 1f)
                menu.actions.indices.forEach { i ->
                    val at = middle + place(i)
                    drawMiddle(glyphs[i], at.x, at.y, ink.ink(menu.grown[i].value),
                        travelContent(menu.out[i].value) * gone)
                }
            }
    )

    Canvas(Modifier.fillMaxSize()) {
        val name = names.getOrNull(menu.picked) ?: return@Canvas
        if (!menu.open) return@Canvas
        val over = menu.rests.minOf { it.y } - 58.dp.toPx()
        val y = if (over > menu.topInset + 20.dp.toPx()) over else menu.rests.maxOf { it.y } + 58.dp.toPx()
        val half = name.size.width / 2f + 16.dp.toPx()
        val x = if (size.width > half * 2f) menu.middle.x.coerceIn(half, size.width - half) else size.width / 2f
        drawMiddle(name, x, y, Color.White)
    }
}

/**
 * Watches a card for a finger that stays put, and from then on gives that finger to the menu. The
 * card's own touch listener asks this first ([onTouch]).
 */
internal class HoldGesture(private val card: View, private val actions: () -> List<HoldAction>) {
    private var menu: HoldMenu? = null
    private var downX = 0f
    private var downY = 0f
    private var x = 0f
    private var y = 0f
    private var touched: View? = null
    private val slop = ViewConfiguration.get(card.context).scaledTouchSlop

    private val gone = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onViewDetachedFromWindow(v: View) = finish(act = false)
    }

    private val held = Runnable {
        val view = touched ?: return@Runnable
        val to = HoldMenu.of(view.context) ?: return@Runnable
        val offered = actions()
        if (!view.isAttachedToWindow || !to.open(card, x, y, offered)) return@Runnable
        menu = to
        // Nothing under it may take the finger back, and the card is to forget it had a press.
        view.parent?.requestDisallowInterceptTouchEvent(true)
        val now = android.os.SystemClock.uptimeMillis()
        val cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
        view.onTouchEvent(cancel)
        cancel.recycle()
        // The page can be closed or the app left with the finger still down, and then no more of
        // it is heard from here.
        view.addOnAttachStateChangeListener(gone)
        UiHaptics.perform(view, UiHaptics.Kind.TAP)
    }

    /** True once the finger is the menu's, and the card is to do nothing with [event] itself. */
    fun onTouch(view: View, event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                finish(act = false)
                touched = view
                downX = event.rawX
                downY = event.rawY
                x = downX
                y = downY
                view.removeCallbacks(held)
                view.postDelayed(held, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> {
                x = event.rawX
                y = event.rawY
                menu?.let {
                    it.move(x, y)
                    return true
                }
                if (hypot(x - downX, y - downY) > slop) view.removeCallbacks(held)
            }
            // A second finger is not a hold.
            MotionEvent.ACTION_POINTER_DOWN -> if (menu == null) view.removeCallbacks(held)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                view.removeCallbacks(held)
                if (menu != null) {
                    finish(act = event.actionMasked == MotionEvent.ACTION_UP)
                    return true
                }
            }
        }
        return menu != null
    }

    private fun finish(act: Boolean) {
        val was = menu ?: return
        menu = null
        touched?.removeOnAttachStateChangeListener(gone)
        was.close(act)
    }
}
