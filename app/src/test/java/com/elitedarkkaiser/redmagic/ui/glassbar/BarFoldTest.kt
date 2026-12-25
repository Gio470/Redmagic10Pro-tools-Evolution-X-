package com.elitedarkkaiser.redmagic.ui.glassbar

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import com.elitedarkkaiser.redmagic.ui.Icons
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The bar's way off the screen and back: what the scroll asks of it, how it moves, and what is
 * drawn and pressed at each stage. And the tabs, one open to its name and the others closed.
 *
 * Drawn without glass, which is the bar this can render: the glass needs API 33 and a hardware
 * canvas. Both go through the same code, with a plain surface standing in for the glass.
 *
 * Set BAR_FOLD_FRAMES to a folder to have every stage written there as an image to look at.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31], application = Application::class, qualifiers = "w412dp-h320dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BarFoldTest {

    private val background = Color(0xFF101014)
    private val container = Color(0xFF2A2A34)
    private val accent = Color(0xFFFF4D5E)

    private val colors = GlassBottomBarColors(
        background = background,
        container = container,
        accent = accent,
        onSurface = Color(0xFFECECF2),
        onSurfaceVariant = Color(0xFFA9A9B6),
        isLightTheme = false
    )

    private val tabs = listOf(
        GlassBottomBarTab(Icons.HOME, "Home"),
        GlassBottomBarTab(Icons.HARDWARE, "Hardware"),
        GlassBottomBarTab(Icons.SOFTWARE, "Software")
    )

    private val stages = mutableListOf<Stage>()

    @After fun close() = stages.forEach { it.close() }

    /**
     * The bar on a screen, composed on a clock this test turns by hand.
     *
     * Not on the clock a ComposeView would pick for itself. That one belongs to the process and
     * is tied to the main looper, which Robolectric swaps out between tests, so what it does in
     * one test depends on which tests ran before it. This one is the stage's own, and a frame
     * happens when [frame] says so, which is also what lets a test stop part way through a spring.
     */
    private inner class Stage(
        val rtl: Boolean = false,
        selected: Int = 0,
        onSettings: Boolean = false,
        val docked: Boolean = false
    ) {
        val collapse = BarCollapseState()
        val selected = mutableIntStateOf(selected)
        val onSettings = mutableStateOf(onSettings)
        val page = mutableStateOf<String?>(null)
        var backs = 0
        var settings = 0

        /** Presses that got past the bar to the screen under it. */
        var contentPresses = 0

        private val clock = BroadcastFrameClock()
        private val scope = CoroutineScope(Dispatchers.Unconfined + clock + Job())
        private val recomposer = Recomposer(scope.coroutineContext)
        private var frameTime = 0L

        val activity: ComponentActivity =
            Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        private val content = View(activity).apply {
            setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) contentPresses++
                true
            }
        }
        val view = ComposeView(activity).apply {
            setParentCompositionContext(recomposer)
            setContent {
                CompositionLocalProvider(
                    LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr
                ) {
                    GlassBarScaffold(
                        contentView = content,
                        isLoading = { false },
                        onSettings = { settings++ },
                        tabs = tabs,
                        selectedIndex = { this@Stage.selected.intValue },
                        onSelected = { this@Stage.selected.intValue = it },
                        colors = colors,
                        isBlurEnabled = false,
                        collapse = collapse,
                        dockedBar = { docked },
                        backTitle = { page.value },
                        onBack = { backs++ },
                        isOnSettings = { this@Stage.onSettings.value },
                        edgeBlur = { false }
                    )
                }
            }
        }
        val density: Float get() = activity.resources.displayMetrics.density

        init {
            stages += this
            scope.launch { recomposer.runRecomposeAndApplyChanges() }
            activity.setContentView(view)
            // Past the bar's own entrance, which slides it up over the first 700ms.
            frames(100)
        }

        /** One 16ms frame: state changes land, animations step, and the screen is laid out. */
        fun frame() {
            Snapshot.sendApplyNotifications()
            frameTime += FRAME_NANOS
            clock.sendFrame(frameTime)
            Snapshot.sendApplyNotifications()
            shadowOf(Looper.getMainLooper()).idle()
        }

        /** [count] frames, and where the fold was after each. */
        fun frames(count: Int): List<Float> = List(count) {
            frame()
            collapse.progress
        }

        fun at(progress: Float): Bitmap {
            runBlocking { collapse.snapTo(progress) }
            frames(3)
            return draw()
        }

        fun draw(): Bitmap {
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            return bitmap
        }

        fun px(dp: Float): Int = (dp * density).roundToInt()

        /** The bar's slot: 312dp wide, in the middle of the screen, 12dp up from the bottom. */
        val barLeft: Int get() = (view.width - px(312f)) / 2
        val barRight: Int get() = (view.width + px(312f)) / 2
        val barMiddle: Int get() = view.height - px(12f + 32f)

        fun tap(x: Int, y: Int) {
            val down = SystemClock.uptimeMillis()
            view.dispatchTouchEvent(
                MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x.toFloat(), y.toFloat(), 0)
            )
            view.dispatchTouchEvent(
                MotionEvent.obtain(down, down + 40, MotionEvent.ACTION_UP, x.toFloat(), y.toFloat(), 0)
            )
            frame()
        }

        fun close() {
            recomposer.cancel()
            scope.cancel()
        }
    }

    private fun near(pixel: Int, color: Color): Boolean {
        val want = color.toArgb()
        return abs(android.graphics.Color.red(pixel) - android.graphics.Color.red(want)) <= 6 &&
            abs(android.graphics.Color.green(pixel) - android.graphics.Color.green(want)) <= 6 &&
            abs(android.graphics.Color.blue(pixel) - android.graphics.Color.blue(want)) <= 6
    }

    /** The rows of [bitmap] between [left] and [right] that hold any pixel [matching], as a range. */
    private fun rowsWith(bitmap: Bitmap, left: Int, right: Int, matching: (Int) -> Boolean): IntRange {
        var first = -1
        var last = -1
        for (y in 0 until bitmap.height) {
            for (x in left until right) {
                if (matching(bitmap.getPixel(x, y))) {
                    if (first < 0) first = y
                    last = y
                    break
                }
            }
        }
        return first..last
    }

    @Test fun scrollLeadsTheBarOnlyPastItsSlop() {
        val bar = BarCollapseState()
        bar.scrollBy(10f)
        assertEquals("inside the slop nothing is asked of the bar", 0f, bar.target, 0f)
        bar.scrollBy(38f)
        assertEquals("half of the fold past the slop", 0.5f, bar.target, 0.001f)
        bar.scrollBy(500f)
        assertEquals(1f, bar.target, 0f)
        bar.scrollBy(-10f)
        assertEquals("and the same slop on the way back", 1f, bar.target, 0f)
        bar.scrollBy(-38f)
        assertEquals(0.5f, bar.target, 0.001f)
        bar.settle(collapsed = false)
        assertEquals(0f, bar.target, 0f)
        bar.scrollBy(10f)
        assertEquals("a settle leaves the bar a full slop from moving again", 0f, bar.target, 0f)
    }

    @Test fun theOpenTabIsWiderThanTheOthersAndTheyFillTheBar() {
        val stage = Stage(selected = 1)
        // One in each tab's own place, which for the closed ones is a good way in from an end.
        stage.tap(stage.barLeft + stage.px(28f), stage.barMiddle)
        stage.frames(90)
        assertEquals(0, stage.selected.intValue)
        stage.tap(stage.barRight - stage.px(4f + 60f + 30f), stage.barMiddle)
        stage.frames(90)
        assertEquals(2, stage.selected.intValue)
        stage.tap(stage.barRight - stage.px(28f), stage.barMiddle)
        assertEquals("the last one is Settings", 1, stage.settings)
        // The first one is open now, and more than a quarter of the bar is its.
        stage.selected.intValue = 0
        stage.frames(90)
        stage.tap(stage.barLeft + stage.px(92f), stage.barMiddle)
        assertEquals("still the first tab's", 0, stage.selected.intValue)
    }

    @Test fun goneNothingIsDrawnAndNothingIsPressed() {
        for (docked in listOf(false, true)) for (rtl in listOf(false, true)) {
            val stage = Stage(rtl = rtl, selected = 1, docked = docked)
            val out = stage.at(0f)
            assertTrue("out, there is a bar", rowsWith(out, 0, out.width) { !near(it, background) }.first >= 0)
            val gone = stage.at(1f)
            assertEquals("docked $docked: gone", -1, rowsWith(gone, 0, gone.width) { !near(it, background) }.first)
            for (x in 20 until stage.view.width step stage.px(30f)) stage.tap(x, stage.barMiddle)
            stage.frames(10)
            assertEquals("no tab took a press", 1, stage.selected.intValue)
            assertEquals("nor did Settings", 0, stage.settings)
            assertEquals("the screen did", (20 until stage.view.width step stage.px(30f)).count(), stage.contentPresses)
            stage.collapse.settle(collapsed = false)
            stage.frames(120)
            val back = stage.draw()
            var changed = 0
            for (x in 0 until out.width step 3) for (y in out.height - stage.px(90f) until out.height step 3) {
                if (out.getPixel(x, y) != back.getPixel(x, y)) changed++
            }
            assertTrue("docked $docked: back as it was ($changed)", changed < 30)
        }
    }

    @Test fun aPageKeepsItsWayOutHoweverFarItIsScrolled() {
        for (docked in listOf(false, true)) {
            val stage = Stage(docked = docked)
            stage.page.value = "Fan LED"
            stage.frames(90)
            stage.at(1f)
            // The bubble: 56dp across, 12dp in from the end, its middle 44dp up.
            stage.tap(stage.view.width - stage.px(40f), stage.view.height - stage.px(44f))
            assertEquals("docked $docked", 1, stage.backs)
            stage.page.value = null
            stage.collapse.settle(collapsed = false)
            stage.frames(120)
            stage.tap(stage.view.width / 2, stage.view.height / 3)
            assertEquals("and the page's bar is gone with it", 1, stage.contentPresses)
        }
    }

    @Test fun aFlingFoldsTheBarOverASpringsTimeAndLandsItDeadOn() {
        val stage = Stage()
        // A fling: the whole fold's worth of scroll and more, inside one frame.
        stage.collapse.scrollBy(400f)
        assertEquals(1f, stage.collapse.target, 0f)
        val folding = stage.frames(90)
        assertTrue("three frames in it has only started: $folding", folding[2] > 0f && folding[2] < 0.3f)
        assertTrue("a tenth of a second in it is well on its way: $folding", folding[6] > 0.2f && folding[6] < 0.8f)
        assertEquals("and it gets there: $folding", 1f, folding.last(), 0.001f)
        assertTrue("without running past: $folding", folding.all { it <= 1.0005f })
        assertEquals("or turning back on the way: $folding", folding.sorted(), folding)
        assertTrue("inside two thirds of a second: $folding", folding[40] > 0.995f)
    }

    @Test fun aPagesBarRunsALittlePastAsItUnfolds() {
        val stage = Stage()
        stage.page.value = "Fan LED"
        stage.frames(60)
        stage.at(1f)
        stage.collapse.settle(collapsed = false)
        val unfolding = stage.frames(90)
        val lowest = unfolding.min()
        assertTrue("the bounce: $unfolding", lowest < -0.01f && lowest > -0.08f)
        assertEquals("settled: $unfolding", 0f, unfolding.last(), 0.001f)
        assertTrue("inside six tenths of a second: $unfolding", abs(unfolding[36]) < 0.005f)
    }

    @Test fun aTurnPartWayBendsTheMotionInsteadOfRestartingIt() {
        val stage = Stage()
        stage.collapse.scrollBy(400f)
        val before = mutableListOf<Float>()
        while (stage.collapse.progress < 0.5f && before.size < 90) before += stage.frames(1)
        val turnedAt = stage.collapse.progress
        assertTrue("caught part way: $before", turnedAt >= 0.5f && turnedAt < 0.9f)
        stage.collapse.settle(collapsed = false)
        val after = stage.frames(90)
        // Carrying its speed, the bar runs on a little past where it was turned before it comes
        // back. Restarted from rest it would head back from that exact point.
        assertTrue("kept moving through the turn ($turnedAt): $after", after.max() > turnedAt + 0.005f)
        assertTrue("but not to the end: $after", after.max() < 0.999f)
        assertEquals("and came all the way back: $after", 0f, after.last(), 0.001f)
    }

    /**
     * Writes the fold as images, when asked to: every stage of it for each tab, and what a fling
     * and the way back look like frame by frame. Never fails on what it draws.
     */
    @Test fun framesOfTheFold() {
        val folder = System.getenv("BAR_FOLD_FRAMES")?.takeIf { it.isNotBlank() }?.let(::File) ?: return
        folder.mkdirs()

        /** One image of [rows] strips of [stage], each cut after [step] has been run for it. */
        fun sheet(name: String, stage: Stage, rows: Int, step: (Int) -> Unit) {
            val width = stage.view.width
            val left = 0
            val top = stage.view.height - stage.px(88f)
            val height = stage.px(88f)
            val sheet = Bitmap.createBitmap(width, height * rows, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(sheet)
            repeat(rows) { row ->
                step(row)
                val strip = Bitmap.createBitmap(stage.draw(), left, top, width, height)
                canvas.drawBitmap(strip, 0f, (row * height).toFloat(), null)
            }
            File(folder, "$name.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }

        val stops = listOf(0f, 0.15f, 0.3f, 0.45f, 0.6f, 0.75f, 0.9f, 1f)
        for (docked in listOf(false, true)) {
            val style = if (docked) "docked" else "floating"
            fun stages(name: String, stage: Stage) = sheet(name, stage, stops.size) { stage.at(stops[it]) }
            stages("$style-cascade", Stage(selected = 1, docked = docked))
            stages("$style-cascade-rtl", Stage(rtl = true, docked = docked))
            stages("$style-cascade-settings", Stage(selected = 1, onSettings = true, docked = docked))

            // In time, a strip every other frame, from a press on another tab.
            val moving = Stage(docked = docked)
            sheet("$style-tab", moving, 14) { if (it == 0) moving.selected.intValue = 2 else moving.frames(2) }
            // A page opening, folding, and closing again while folded.
            val page = Stage(docked = docked)
            sheet("$style-page", page, 14) {
                when (it) {
                    0 -> page.page.value = "Fan LED"
                    5 -> { page.frames(40); page.at(0.5f) }
                    6 -> page.at(1f)
                    7 -> { page.page.value = null; page.collapse.settle(collapsed = false) }
                    else -> page.frames(3)
                }
            }
        }
    }

    private companion object {
        const val FRAME_NANOS = 16_000_000L
    }
}
