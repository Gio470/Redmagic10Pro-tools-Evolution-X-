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
 * The floating bar's fold: what the scroll asks of it, how it moves, and what it draws at each
 * stage on the way from a row of tabs down to the one bubble beside the Settings button.
 *
 * Drawn without glass, which is the bar this can render: the glass needs API 33 and a hardware
 * canvas. Both bars fold through the same code, with a plain surface standing in for the glass.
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
    private inner class Stage(val rtl: Boolean = false, selected: Int = 0, onSettings: Boolean = false) {
        val collapse = BarCollapseState()
        val selected = mutableIntStateOf(selected)
        val onSettings = mutableStateOf(onSettings)
        var expands = 0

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
                        onSettings = {},
                        tabs = tabs,
                        selectedIndex = { this@Stage.selected.intValue },
                        onSelected = { this@Stage.selected.intValue = it },
                        colors = colors,
                        isBlurEnabled = false,
                        collapse = collapse,
                        onBarExpand = { expands++ },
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

        /** The bar's slot: 236dp wide, ending 80dp in from the end edge, 12dp up from the bottom. */
        val barLeft: Int get() = view.width - px(80f + 236f)
        val barRight: Int get() = view.width - px(80f)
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

    /** The surface is 94% of the container colour over the background. */
    private val surface: Color
        get() = Color(
            red = container.red * 0.94f + background.red * 0.06f,
            green = container.green * 0.94f + background.green * 0.06f,
            blue = container.blue * 0.94f + background.blue * 0.06f
        )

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

    @Test fun outIsTheWholeBarAndFoldedIsOneBubbleAtItsEnd() {
        val stage = Stage()
        val out = stage.at(0f)
        val y = stage.barMiddle
        // Just inside each end of the capsule, on its centre line, in the 4dp of bare surface
        // there is around the tabs.
        assertTrue("start end of the bar", near(out.getPixel(stage.barLeft + stage.px(2f), y), surface))
        assertTrue("end end of the bar", near(out.getPixel(stage.barRight - stage.px(2f), y), surface))

        val folded = stage.at(1f)
        assertTrue(
            "folded, the start end is back to the page",
            near(folded.getPixel(stage.barLeft + stage.px(2f), y), background)
        )
        assertTrue(
            "nothing left of the bar outside the bubble",
            near(folded.getPixel(stage.barRight - stage.px(56f + 8f), y), background)
        )
        // The bubble is 56dp across against the end edge; these are inside it, either side of
        // the icon in its middle.
        assertTrue("bubble, end side", near(folded.getPixel(stage.barRight - stage.px(5f), y), surface))
        assertTrue("bubble, start side", near(folded.getPixel(stage.barRight - stage.px(51f), y), surface))
        // And it is 56dp tall, not the bar's 64: 30dp above the centre line is outside it.
        assertTrue(
            "the bubble is a circle",
            near(folded.getPixel(stage.barRight - stage.px(28f), y - stage.px(30f)), background)
        )
    }

    @Test fun partWayItIsARowOfIconsWithNoLabels() {
        val stage = Stage(selected = 1)
        // Where the labels' letters are, clear of the icons once those are on the centre line:
        // the band from 13dp to 20dp under it. Out, that band is full of them.
        val labels = (stage.barMiddle + stage.px(13f))..(stage.barMiddle + stage.px(20f))
        val out = stage.at(0f)
        var written = 0
        for (x in stage.barLeft until stage.barRight) {
            for (y in labels) {
                val pixel = out.getPixel(x, y)
                if (!near(pixel, surface) && !near(pixel, background)) written++
            }
        }
        assertTrue("out, the labels are there to be read ($written)", written > 300)

        val row = stage.at(0.4f)
        var ink = 0
        for (x in stage.barLeft until stage.barRight) {
            for (y in labels) {
                val pixel = row.getPixel(x, y)
                if (!near(pixel, surface) && !near(pixel, background)) ink++
            }
        }
        // What is left is the soft edge of the bar's own start end, which now crosses the band.
        assertTrue("part way, the labels have gone ($ink of $written)", ink < written / 10)
        // All three icons are still there, on the centre line: three runs of ink along it.
        var runs = 0
        var gap = stage.px(8f)
        for (x in stage.barLeft until stage.barRight) {
            val pixel = row.getPixel(x, stage.barMiddle)
            if (!near(pixel, surface) && !near(pixel, background)) {
                if (gap >= stage.px(8f)) runs++
                gap = 0
            } else {
                gap++
            }
        }
        assertEquals("three icons in a row", 3, runs)
    }

    @Test fun foldedBubbleShowsTheSelectedTabInTheAccent() {
        for (selected in tabs.indices) {
            val stage = Stage(selected = selected)
            val folded = stage.at(1f)
            val centreX = stage.barRight - stage.px(28f)
            var accented = 0
            var other = 0
            for (x in centreX - stage.px(12f)..centreX + stage.px(12f)) {
                for (y in stage.barMiddle - stage.px(12f)..stage.barMiddle + stage.px(12f)) {
                    val pixel = folded.getPixel(x, y)
                    if (near(pixel, accent)) accented++ else if (!near(pixel, surface)) other++
                }
            }
            assertTrue("tab $selected: its icon is in the middle of the bubble ($accented)", accented > 40)
            // Anti-aliased edges of that icon are neither colour; a second icon would be many more.
            assertTrue("tab $selected: and nothing else is ($other against $accented)", other < accented * 3)
        }
    }

    @Test fun foldedIconSitsLevelWithTheSettingsGear() {
        // Hardware's glyph is as tall above its middle as below, like the gear, so the two can be
        // compared by where their ink starts and ends.
        val stage = Stage(selected = 1)
        val folded = stage.at(1f)
        val icon = rowsWith(folded, stage.barRight - stage.px(56f), stage.barRight) { near(it, accent) }
        val gear = rowsWith(folded, folded.width - stage.px(12f + 56f), folded.width - stage.px(12f)) {
            near(it, colors.onSurface)
        }
        val iconMiddle = (icon.first + icon.last) / 2f
        val gearMiddle = (gear.first + gear.last) / 2f
        assertTrue("icon rows $icon, gear rows $gear", icon.first >= 0 && gear.first >= 0)
        assertEquals("icon rows $icon, gear rows $gear", gearMiddle, iconMiddle, stage.px(1f).toFloat())
        assertEquals("and both on the bar's centre line", stage.barMiddle.toFloat(), iconMiddle, stage.px(1f).toFloat())
    }

    @Test fun pressingTheBubbleBringsTheBarBack() {
        val stage = Stage()
        stage.at(1f)
        stage.tap(stage.barRight - stage.px(28f), stage.barMiddle)
        assertEquals(1, stage.expands)
        assertEquals("heading back out at once", 0f, stage.collapse.target, 0f)
        stage.frames(90)
        assertEquals("and there once the spring has run", 0f, stage.collapse.progress, 0.001f)
        assertEquals("the press was not taken for a tab", 0, stage.selected.intValue)
        // Out again, the tabs are tabs: pressing the last one selects it.
        stage.tap(stage.barRight - stage.px(42f), stage.barMiddle)
        stage.frames(30)
        assertEquals(2, stage.selected.intValue)
    }

    @Test fun foldedOnlyTheBubbleIsLeftToPress() {
        val stage = Stage(selected = 1)
        stage.tap(stage.view.width / 2, stage.view.height / 3)
        assertEquals("a press well clear of the bar reaches the screen under it", 1, stage.contentPresses)

        stage.at(1f)
        // Just clear of the bubble on each side. The tabs that have gone are still standing
        // there, drawn clear, and so is the one that is left, which is wider than the bubble.
        stage.tap(stage.barRight - stage.px(56f + 14f), stage.barMiddle)
        stage.tap(stage.barRight - stage.px(56f + 4f), stage.barMiddle)
        stage.tap(stage.barRight + stage.px(6f), stage.barMiddle)
        // And where the bar was before it folded.
        stage.tap(stage.barLeft + stage.px(38f), stage.barMiddle)
        stage.frames(30)
        assertEquals("no tab took any of them", 1, stage.selected.intValue)
        assertEquals("nor did the bubble", 0, stage.expands)
        assertEquals("the bar is still folded", 1f, stage.collapse.progress, 0.001f)
        assertEquals("they all went to the screen under the bar", 5, stage.contentPresses)
    }

    @Test fun foldedOnlyTheBubbleIsLeftToPressRightToLeft() {
        val stage = Stage(rtl = true, selected = 1)
        stage.at(1f)
        // Mirrored: the bubble is the 56dp that starts 80dp in from the left.
        val bubbleLeft = stage.px(80f)
        val bubbleRight = stage.px(80f + 56f)
        stage.tap(bubbleRight + stage.px(14f), stage.barMiddle)
        stage.tap(bubbleRight + stage.px(4f), stage.barMiddle)
        stage.tap(bubbleLeft - stage.px(6f), stage.barMiddle)
        stage.frames(30)
        assertEquals("no tab took any of them", 1, stage.selected.intValue)
        assertEquals("nor did the bubble", 0, stage.expands)
        assertEquals("they all went to the screen under the bar", 3, stage.contentPresses)

        stage.tap((bubbleLeft + bubbleRight) / 2, stage.barMiddle)
        assertEquals("the bubble itself still brings the bar back", 1, stage.expands)
    }

    @Test fun aFlingFoldsTheBarOverASpringsTimeAndLandsItDeadOn() {
        val stage = Stage()
        // A fling: the whole fold's worth of scroll and more, inside one frame.
        stage.collapse.scrollBy(400f)
        assertEquals(1f, stage.collapse.target, 0f)
        val folding = stage.frames(90)
        assertTrue("three frames in it has only started: $folding", folding[2] > 0f && folding[2] < 0.5f)
        assertTrue("a tenth of a second in it is well on its way: $folding", folding[6] > 0.4f && folding[6] < 0.95f)
        assertEquals("and it gets there: $folding", 1f, folding.last(), 0.001f)
        assertTrue("without running past: $folding", folding.all { it <= 1.0005f })
        assertEquals("or turning back on the way: $folding", folding.sorted(), folding)
        assertTrue("inside half a second: $folding", folding[30] > 0.995f)
    }

    @Test fun unfoldingRunsALittlePastAndComesBack() {
        val stage = Stage()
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
            // The end of the screen the bar is on, with some room past the bar's start edge.
            val width = stage.view.width - (stage.barLeft - stage.px(24f)).coerceAtLeast(0)
            val left = if (stage.rtl) 0 else stage.view.width - width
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

        val stops = listOf(-0.04f, 0f, 0.1f, 0.2f, 0.3f, 0.45f, 0.6f, 0.8f, 1f)
        fun stages(name: String, stage: Stage) = sheet(name, stage, stops.size) { stage.at(stops[it]) }
        for (selected in tabs.indices) stages("ltr-tab$selected", Stage(selected = selected))
        stages("rtl-tab0", Stage(rtl = true, selected = 0))
        stages("ltr-settings", Stage(selected = 1, onSettings = true))

        // In time: a strip every other frame, 32ms apart, from the moment of a fling down and
        // then from the moment the bar is sent back out.
        val moving = Stage(selected = 1)
        sheet("time-fold", moving, 10) { if (it == 0) moving.collapse.scrollBy(400f) else moving.frames(2) }
        moving.frames(60)
        sheet("time-unfold", moving, 12) {
            if (it == 0) moving.collapse.settle(collapsed = false) else moving.frames(2)
        }
    }

    private companion object {
        const val FRAME_NANOS = 16_000_000L
    }
}
