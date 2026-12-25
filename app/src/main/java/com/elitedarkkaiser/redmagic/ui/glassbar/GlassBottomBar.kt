package com.elitedarkkaiser.redmagic.ui.glassbar

// Ported from Gio470/NPatch (branch `miuix`):
//   manager/src/main/java/top/nkbe/npatch/ui/component/FloatingGlassBottomBar.kt
//   manager/src/main/java/top/nkbe/npatch/ui/component/miuix/animation/InteractiveHighlight.kt
// The AGSL press-highlight shader and the real-time blur/lens/vibrancy backdrop are the original's.
// The tabs, the pill's motion and the slide from tab to tab are this app's own: see LiquidTabs.kt.

import android.annotation.SuppressLint
import android.graphics.RuntimeShader
import android.view.View
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.material3.Text
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import com.elitedarkkaiser.redmagic.ui.CardBackdrop
import com.elitedarkkaiser.redmagic.ui.DrawerLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.invisibleToUser
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.fastCoerceIn
import androidx.compose.ui.util.fastRoundToInt
import androidx.compose.ui.util.lerp
import androidx.compose.ui.viewinterop.AndroidView
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign

/**
 * One tab's identity, shaped like NPatch's own MainTab.
 *
 * One glyph rather than NPatch's filled/outlined pair: these come from Font Awesome's solid face,
 * which has no outlined twin, and the bar already separates the selected tab from the rest by
 * colour and by the pill drawn behind it.
 */
data class GlassBottomBarTab(
    /** A Font Awesome codepoint from [com.elitedarkkaiser.redmagic.ui.Icons]. */
    val glyph: String,
    val label: String,
    /** Drawn in place of [glyph], for the one icon the face has not got. */
    val mark: RedMagicMark? = null
)

/**
 * Colors the bar samples instead of NPatch's `COUITheme.colorScheme.*`, so it stays driven by
 * RedMagic's own Material You dynamic palette rather than a second theming system.
 */
data class GlassBottomBarColors(
    val background: Color,
    val container: Color,
    val accent: Color,
    val onSurface: Color,
    /** The unselected tab's colour. Dimmer and greyer than [onSurface], which in a generated dark
     *  palette is a near-white only a couple of tones off the accent. */
    val onSurfaceVariant: Color = onSurface,
    val isLightTheme: Boolean,
    // Only read by the animated background (see BackgroundType) to give its shapes some variety
    // instead of every one of them reading as the same accent color.
    val secondaryAccent: Color = accent,
    val tertiaryAccent: Color = accent,
    /**
     * The theme's accent as the palette has it, which is where the glass takes its colour from
     * when Dynamic tint is on. Not [accent]: that one is pushed to be vivid whatever the theme
     * is, and glass in a colour the theme does not have is not the theme's colour.
     */
    val tintSource: Color = accent,
    /** What is written on a glass button over the bar that is on, which takes [tintSource]. */
    val onButtonOn: Color = background
)

/**
 * The colour a bar's glass is washed with: neutral, or the theme's own colour with Dynamic tint
 * on, and in either case as much of it as the Tint asks for.
 */
private fun GlassBottomBarColors.glassWash(effects: com.elitedarkkaiser.redmagic.ui.GlassPrefs.Effects): Color =
    Color(
        com.elitedarkkaiser.redmagic.ui.GlassTint.bar(
            background.toArgb(), isLightTheme, effects.tintAlpha,
            accent = if (effects.themedTint) tintSource.toArgb() else null
        )
    )

/**
 * The press highlight is an AGSL RuntimeShader, which needs API 33 — the same gate NPatch uses
 * (ThemeConfig.isFloatingGlassBottomBarBlurSupported). Below that the bar falls back to the
 * plain non-blurred pill instead of crashing.
 */
fun isGlassBlurSupported(): Boolean =
    android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU

// NPatch's tab width. It decides the pill's shape as much as the layout: the pill is CircleShape
// (a 50% corner radius), so against the 56dp pill height this 76dp gives the capsule NPatch has,
// while a near-square tab would render the very same shape as a circle.
//
// Narrowed on a screen too small for all of them at this width.
private val FloatingBottomBarItemMaxWidth = 76.dp
private val FloatingBottomBarHorizontalPadding = 4.dp

/** On the floating bar: the space at each end of a tab that is open, inside its pill. */
private val FloatingTabPadding = 14.dp

/** The docked bar's row of tabs: its height, the space at its ends, and its pill. */
private val DockedRowHeight = 64.dp
private val DockedEndPadding = 8.dp
private val DockedPillHeight = 46.dp
private val DockedTabPadding = 22.dp

// A page's back bar folds to a bubble in the corner. The numbers below are where in that fold,
// 0 to 1, each part of it ends.

/** The bar is down to the height of the bubble; from here on it only gets shorter. */
private const val HeightSettleEnd = 0.5f

/** From here on the bar is one button, the bubble. */
private const val BubbleStart = 0.5f

internal fun smoothstep(from: Float, to: Float, x: Float): Float {
    val t = ((x - from) / (to - from)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/**
 * The fold of a page's back bar, from the whole bar down to one bubble holding the back button.
 *
 * Both styles of bar fold this way and differ only in where they start. The floating one is a
 * capsule to begin with (see [BackGlassBar]). The docked one starts as wide as the screen and
 * seated on its bottom edge, so it has to come away from both first: that is what the edges here
 * are for. The row of tabs does not fold: it leaves the way [BarCascade] has it.
 *
 * Everything is read in layout, graphics layers and draw blocks, so the fold redraws the bar
 * without recomposing it.
 */
@Stable
private class BarFold(
    /** 0 out, 1 folded, and a little under 0 on the bounce that ends an unfold. */
    val progress: () -> Float,
    /** The page has gone and the bar with it: it may still be seen, and is not to be pressed. */
    val away: Boolean = false
) {
    /** The fold without its bounce. */
    val fraction: Float get() = progress().coerceIn(0f, 1f)

    /**
     * Whether the bar has gone far enough to be the bubble. From here the bubble is the bar's one
     * control (see [FoldedBarButton]).
     *
     * A state of its own, so that what reads it is told when it flips, twice in a fold and back,
     * and not on every frame in between.
     */
    val folded: Boolean by derivedStateOf { progress() > BubbleStart }

    /** How far the bar has come down to the bubble's height: all the way by half way through. */
    val lowered: Float get() = smoothstep(0f, HeightSettleEnd, fraction)

    /** The docked bar's start edge, in px from its slot's. */
    fun Density.dockedStart(barWidth: Float): Float =
        lerp(0f, barWidth - BarHorizontalPadding.toPx() - BubbleDiameter.toPx(), fraction)

    /** Its end edge, which steps in from the screen's as the bar comes away from the bottom. */
    fun Density.dockedEnd(barWidth: Float): Float = barWidth - BarHorizontalPadding.toPx() * lowered

    /** How far, in px, the docked bar is above where it rests: the bounce that ends its unfold. */
    fun Density.rise(): Float = (-progress()).coerceAtLeast(0f) * DockedBounce.toPx()
}

/** The space above and below a page's back button on the docked bar, which it makes as high as
 *  the row of tabs. */
private val DockedRowPadding = 8.dp

/**
 * How far above the navigation inset the docked bar's bubble stands: where the floating bar's
 * does, so both styles fold down to the same spot.
 */
private val DockedBubbleLift = 16.dp

/**
 * How high the docked bar's top edge would go at a fold of -1. The spring that unfolds the bar
 * runs under 0 by a few hundredths, so this comes to a rise of a few dp: the bar lands and settles.
 */
private val DockedBounce = 140.dp

/**
 * Sizes and places the docked bar's surface, which is the one surface for the row of tabs and for
 * a page's back bar.
 *
 * For the tabs it is the whole slot, as wide as the screen and running on down past the bottom of
 * it, and leaves by going down whole ([BarCascade]). For a page it folds to a circle
 * [BubbleDiameter] across: over the first half it comes away from the edges, its bottom lifting into
 * view, its end edge stepping in and its corners rounding up, and from there it only shortens.
 * From one to the other it goes edge by edge.
 *
 * A real change of size rather than a scale. Scaled, its round corners and everything drawn on it
 * squash, and glass under a scale it does not know about samples the wrong part of what is behind.
 *
 * [sunk] is how much of the slot's height is under the row of tabs: the rounding that is pushed
 * off the screen, and the navigation inset.
 */
private fun Modifier.dockedPlacement(
    fold: BarFold,
    cascade: BarCascade,
    sunk: Dp,
    /** A page is open. While one closes the bar is on the screen, and is not to leave it. */
    pageOpen: Boolean,
    /** How far the bar is a page's back row and not the row of tabs. */
    backness: () -> Float
): Modifier = layout { measurable, constraints ->
    if (!constraints.hasBoundedWidth || !constraints.hasBoundedHeight) {
        val placeable = measurable.measure(constraints)
        return@layout layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }
    val slotWidth = constraints.maxWidth
    val slotHeight = constraints.maxHeight
    val into = backness().coerceIn(0f, 1f)
    val down = if (into > 0f && !pageOpen) 0f else slotHeight * cascade.sunk
    val lowered = fold.lowered
    val bubbleBottom = slotHeight - sunk.toPx() - DockedBubbleLift.toPx()
    val start = lerp(0f, with(fold) { dockedStart(slotWidth.toFloat()) }, into)
    val end = lerp(slotWidth.toFloat(), with(fold) { dockedEnd(slotWidth.toFloat()) }, into)
    val top = lerp(down, lerp(0f, bubbleBottom - BubbleDiameter.toPx(), lowered) - with(fold) { rise() }, into)
    val bottom = lerp(slotHeight + down, lerp(slotHeight.toFloat(), bubbleBottom, lowered), into)
    // Sized first and then placed from its end and bottom edges, so that folded it is exactly the
    // bubble's size whatever its edges come to when they are rounded to whole pixels.
    val width = (end - start).fastRoundToInt().coerceAtLeast(0)
    val height = (bottom - top).fastRoundToInt().coerceAtLeast(0)
    val placeable = measurable.measure(Constraints.fixed(width, height))
    layout(slotWidth, slotHeight) {
        if (into > 0f || !cascade.gone) {
            placeable.placeRelative(end.fastRoundToInt() - width, bottom.fastRoundToInt() - height)
        }
    }
}

/**
 * Top-level entry point: hosts [contentView] (this app's classic-View screen content) full-bleed
 * and floats the NPatch glass bar over it.
 */
@Composable
fun GlassBarScaffold(
    contentView: View,
    isLoading: () -> Boolean,
    onSettings: () -> Unit,
    tabs: List<GlassBottomBarTab>,
    selectedIndex: () -> Int,
    onSelected: (Int) -> Unit,
    colors: GlassBottomBarColors,
    isBlurEnabled: Boolean = isGlassBlurSupported(),
    backgroundType: com.elitedarkkaiser.redmagic.ui.backgrounds.BackgroundType =
        com.elitedarkkaiser.redmagic.ui.backgrounds.BackgroundType.NONE,
    /** How far the bar has gone from the screen, led by the shared content scroll (see
     *  MainActivity's onContentScrollDelta): the row of tabs leaves it altogether, and a page's
     *  back bar folds down to a bubble. */
    collapse: BarCollapseState,
    /** True while Settings is the screen showing, and so the tab picked, whatever
     *  [selectedIndex] says. It is the last tab of the row and not one of [tabs]. */
    isOnSettings: () -> Boolean = { false },
    /**
     * Swaps the floating pill for the docked bar ported from AxManager -- full width, seated on
     * the bottom edge. See [DockedGlassBottomBar].
     */
    dockedBar: () -> Boolean = { false },
    /** Essentials-style blur under the top edge and the bottom bar. See [EdgeBlur]. */
    edgeBlur: () -> Boolean = { true },
    /** What the loading screen says it is waiting on. */
    loadingMessage: () -> String = { "Starting up…" },
    /**
     * The blur/refraction numbers both bars are drawn with, set in the Glass playground. A lambda
     * rather than a value so a change applies on the next frame.
     */
    effects: () -> com.elitedarkkaiser.redmagic.ui.GlassPrefs.Effects = { com.elitedarkkaiser.redmagic.ui.GlassPrefs.DEFAULT },
    /**
     * The name of the page currently open over the tabs, or null when none is.
     *
     * Non-null puts the bar in back mode -- see [BackGlassBar]. A page opened from a row is the
     * one place a tab row has nothing to say, so the bar spends that time being the way out of it
     * instead.
     */
    backTitle: () -> String? = { null },
    onBack: () -> Unit = {},
    /** The glass controls over the bar, and the power button on it. See [GlassControls]. */
    controls: GlassControls = remember { GlassControls() }
) {
    val cardBackground = rememberGraphicsLayer()
    val hostView = LocalView.current
    DisposableEffect(cardBackground) {
        onDispose { CardBackdrop.clear(cardBackground) }
    }
    // Also recorded for the edge blur alone, when the bar itself is set to plain.
    val backdrop = if (isBlurEnabled || (edgeBlur() && isGlassBlurSupported())) {
        rememberLayerBackdrop {
            drawRect(colors.background)
            drawContent()
        }
    } else {
        null
    }

    // The fold's spring runs on this composition's frame clock, so it is handed the scope to run in.
    val collapseScope = rememberCoroutineScope()
    val pageTitle by rememberUpdatedState(backTitle)
    SideEffect {
        collapse.scope = collapseScope
        // Asked each time the bar is sent somewhere, which can be before this has composed again.
        collapse.folding = { pageTitle() != null }
    }
    HoldForScreenReader(collapse)
    // What leaves with the scroll, the same for both styles of bar: the tabs and Settings, from
    // the one farthest from where you are. Animated, so a change of tab part way through turns
    // the order round smoothly.
    val row = remember(tabs) {
        tabs + GlassBottomBarTab(com.elitedarkkaiser.redmagic.ui.Icons.SETTINGS, "Settings")
    }
    val current = { if (isOnSettings()) tabs.size else selectedIndex() }
    val onPicked = { index: Int -> if (index == tabs.size) onSettings() else onSelected(index) }
    val here = animateFloatAsState(
        targetValue = current().toFloat(),
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "barCascadeOrder"
    )
    val cascade = remember(collapse, row.size) {
        BarCascade(row.size, { collapse.progress }, { here.value })
    }

    val holdMenu = rememberHoldMenu(collapse)

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        // The background fill/animation and contentView are recorded into the backdrop TOGETHER,
        // as one Box, rather than attaching layerBackdrop to contentView alone. The blur/lens
        // effects below (bar, loading overlay) all sample that one recorded layer, and
        // contentView's own root is deliberately left transparent now (see MainUiLauncher) so an
        // animated background can show through its gaps -- recording contentView alone would then
        // capture those gaps as literal transparent holes, which blur badly (a bright seam where
        // recorded-transparent meets recorded-opaque, worst right at the screen edges).
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithContent {
                        cardBackground.record { this@drawWithContent.drawContent() }
                        drawLayer(cardBackground)
                        CardBackdrop.update(cardBackground, hostView, this)
                    }
                    .background(colors.background)
            ) {
                if (backgroundType != com.elitedarkkaiser.redmagic.ui.backgrounds.BackgroundType.NONE) {
                    val scheme = if (colors.isLightTheme) {
                        androidx.compose.material3.lightColorScheme(
                            primary = colors.accent,
                            secondary = colors.secondaryAccent,
                            tertiary = colors.tertiaryAccent,
                            background = colors.background
                        )
                    } else {
                        androidx.compose.material3.darkColorScheme(
                            primary = colors.accent,
                            secondary = colors.secondaryAccent,
                            tertiary = colors.tertiaryAccent,
                            background = colors.background
                        )
                    }
                    androidx.compose.material3.MaterialTheme(colorScheme = scheme) {
                        com.elitedarkkaiser.redmagic.ui.backgrounds.AnimatedBackground(
                            type = backgroundType,
                            resolvedType = remember(backgroundType) {
                                if (backgroundType == com.elitedarkkaiser.redmagic.ui.backgrounds.BackgroundType.RANDOM) {
                                    com.elitedarkkaiser.redmagic.ui.backgrounds.BackgroundType.RANDOMIZABLE.random()
                                } else {
                                    null
                                }
                            }
                        )
                    }
                }
            }

            AndroidView(
                factory = { contentView },
                modifier = Modifier.fillMaxSize()
            )
            HoldBackground(holdMenu)
        }

        if (edgeBlur()) {
            // The status bar is hidden in this app, so the band is sized for the cutout area
            // plus the start of the content, and grows with the status bar when it is shown.
            val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
            EdgeBlur(
                backdrop = if (isGlassBlurSupported()) backdrop else null,
                tint = colors.container,
                top = true,
                height = topInset * 1.15f + 48.dp,
                modifier = Modifier.align(Alignment.TopCenter)
            )
            EdgeBlur(
                backdrop = if (isGlassBlurSupported()) backdrop else null,
                tint = colors.container,
                top = false,
                height = 130.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
                modifier = Modifier.align(Alignment.BottomCenter)
            )
        }

        // NPatch's 76dp tabs, narrowed only if this screen can't seat them all at that width.
        val available = maxWidth - BarHorizontalPadding * 2 - FloatingBottomBarHorizontalPadding * 2
        val itemMinWidth = minOf(FloatingBottomBarItemMaxWidth, available / row.size)

        // The bar has two faces, the row of tabs and a page's back bar, and goes from one to the
        // other on a spring instead of being swapped between frames: 0 is the tabs, 1 the back bar.
        val back = backTitle()
        val pageOpen = back != null
        val swap = remember { Animatable(if (pageOpen) 1f else 0f) }
        val still = rememberStill()
        LaunchedEffect(pageOpen) { swap.go(if (pageOpen) 1f else 0f, SwapSpring, still()) }
        // The name the back bar goes out under, when there is no longer a page to ask.
        val titleKept = remember { arrayOf("") }
        if (back != null) titleKept[0] = back
        val shownTitle = back ?: titleKept[0]
        val pageOpenNow by rememberUpdatedState(pageOpen)
        // The back bar is there from the frame a page opens until it has finished leaving. A state
        // of its own, so the change of face redraws the bar each frame and recomposes it twice.
        val backShowing by remember { derivedStateOf { pageOpenNow || swap.value > 0f } }
        val power = rememberBarPower(controls, collapse, pageOpen) { swap.value }

        if (dockedBar()) {
            AnimatedVisibility(
                visible = !isLoading(),
                modifier = Modifier.align(Alignment.BottomCenter),
                enter = fadeIn(tween(durationMillis = 450, delayMillis = 250)) +
                    slideInVertically(
                        animationSpec = tween(durationMillis = 450, delayMillis = 250),
                        initialOffsetY = { it }
                    ),
                exit = fadeOut(tween(durationMillis = 150)) +
                    slideOutVertically(
                        animationSpec = tween(durationMillis = 150),
                        targetOffsetY = { it }
                    )
            ) {
                // One surface for both faces, the row of tabs' own. A page's back row is laid over
                // it while there is a page, and for the moment after, and the two rows trade
                // places on it while it comes down to the height of whichever is staying.
                Box(contentAlignment = Alignment.BottomCenter) {
                    DockedGlassBottomBar(
                        tabs = row,
                        current = current,
                        onPicked = onPicked,
                        collapse = collapse,
                        cascade = cascade,
                        colors = colors,
                        backdrop = backdrop,
                        isBlurEnabled = isBlurEnabled,
                        effects = effects(),
                        away = pageOpen,
                        swap = { swap.value }
                    )
                    if (backShowing) {
                        DockedBackGlassBar(
                            title = shownTitle,
                            onBack = onBack,
                            colors = colors,
                            effects = effects(),
                            collapse = collapse,
                            live = pageOpen,
                            swap = { swap.value },
                            power = power
                        )
                    }
                }
            }
        } else AnimatedVisibility(
            visible = !isLoading(),
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = fadeIn(tween(durationMillis = 450, delayMillis = 250)) +
                slideInVertically(
                    animationSpec = tween(durationMillis = 450, delayMillis = 250),
                    initialOffsetY = { it }
                ),
            exit = fadeOut(tween(durationMillis = 150)) +
                slideOutVertically(
                    animationSpec = tween(durationMillis = 150),
                    targetOffsetY = { it }
                )
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    // NPatch: 12.dp + the navigation bar inset (MainScreen.kt).
                    .padding(
                        bottom = 12.dp + WindowInsets.navigationBars
                            .asPaddingValues()
                            .calculateBottomPadding()
                    ),
                contentAlignment = Alignment.Center
            ) {
                val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
                // Both faces share the slot. The row of tabs is always here; a page's back bar is
                // under it while there is a page, and for the moment after. What goes from one to
                // the other is a single surface, the back bar's: it starts out exactly where the
                // row of tabs' is and gives it back there (see BackGlassBar), while what is on
                // each of them fades and slides the way the page itself does.
                var tabRowWidth by remember { mutableIntStateOf(0) }
                // Far enough down for all of the bar, its shadow with it, to be off the screen.
                val depth = 88.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

                if (backShowing) {
                    // First, and so under the row of tabs: its surface is solid, and laid over
                    // them it would hide the tabs it is taking over from before they had faded.
                    // With a page open nothing on the row of tabs takes a press (BarFold.away),
                    // so a press there comes through to this. The whole width of the screen, and
                    // it keeps its own distance from the edges: folded, it is a bubble in the
                    // corner.
                    BackGlassBar(
                        title = shownTitle,
                        onBack = onBack,
                        colors = colors,
                        backdrop = backdrop,
                        isBlurEnabled = isBlurEnabled,
                        effects = effects(),
                        collapse = collapse,
                        live = pageOpen,
                        swap = { swap.value },
                        tabRowWidth = { tabRowWidth },
                        // Not as the page closes: that bar is on the screen, and stays on it.
                        tabRowDown = { if (pageOpen) depth.toPx() * cascade.sunk else 0f },
                        power = power
                    )
                }

                // Leaves the screen as the content scrolls down, and comes back as it scrolls up:
                // BarCollapseState is the motion and BarCascade what it does. The slot it is laid
                // out in stays where it is and nothing out here moves it, because glass that is
                // slid about from outside goes on showing what was behind it where it started.
                Box(
                    modifier = Modifier
                        .onSizeChanged { tabRowWidth = it.width }
                        .graphicsLayer {
                            val gone = tabsHidden(swap.value, collapse.progress, pageOpen)
                            alpha = 1f - gone
                            translationX = -SwapSlide.toPx() * gone * if (isLtr) 1f else -1f
                        }
                ) {
                    FloatingGlassBottomBar(
                        tabs = row,
                        tabWidth = itemMinWidth,
                        current = current,
                        onPicked = onPicked,
                        cascade = cascade,
                        depth = depth,
                        colors = colors,
                        backdrop = if (isBlurEnabled) backdrop else null,
                        effects = effects(),
                        away = pageOpen,
                        handedOff = { backShowing }
                    )
                }
            }
        }

        val glass = if (isBlurEnabled) backdrop else null
        GlassControlsLayer(
            controls = controls,
            colors = colors,
            backdrop = glass,
            effects = effects(),
            collapse = collapse,
            docked = dockedBar(),
            navigationInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
            ready = !isLoading(),
            pageOpen = pageOpen
        )
        HoldActions(holdMenu, colors, glass, effects())

        // Last in the Box, so it covers the bar too: while loading the bar must be both hidden
        // and unreachable, and on the way out the bar slides back in *behind* the clearing blur
        // rather than popping in sharp on top of it.
        LoadingOverlay(
            isLoading = isLoading,
            colors = colors,
            message = loadingMessage,
            modifier = Modifier.align(Alignment.Center)
        )

        // Over all of it: the drawers CardDrawer opens, blurring this backdrop behind them.
        DrawerLayer(glass)
    }
}

/** NPatch applies this to the bar itself (MainScreen.kt: `Modifier.padding(horizontal = 12.dp)`). */
private val BarHorizontalPadding = 12.dp

/** The size of the bubble a page's back bar folds down to. */
private val BubbleDiameter = 56.dp

/** The space between the floating back bar's ends and what is on it. */
private val BackBarPadding = 8.dp

/** The back button: the disc the arrow is on. */
private val BackButtonSize = 48.dp

/** How far in from the screen's edges the docked back bar's button and title stand. */
private val DockedBackInset = 12.dp

/** The back button's disc has faded out, leaving the arrow on the bar's own surface. */
private const val BackDiscFadeEnd = 0.5f

/**
 * The page's name has faded out. Early: the name rides the bar's start edge, which is on its way
 * to the far corner, and has to be gone before that carries it past the bar's end edge.
 */
private const val BackTitleFadeEnd = 0.2f

/**
 * The spring the bar goes between its row of tabs and a page's back bar on. Without a bounce: at
 * each end of it one surface is handed over for another drawn in the same place, and a spring
 * that ran past the end would hand it over, take it back and hand it over again.
 */
private val SwapSpring = spring<Float>(dampingRatio = 1f, stiffness = 380f, visibilityThreshold = 0.001f)

/** How far through the change of face the row of tabs has faded out. */
private const val SwapTabsGone = 0.4f

/**
 * How far the row of tabs is hidden, [swap] of the way to a page's back bar. As the page closes
 * the tabs wait besides for that bar to have unfolded, or they would be standing beside it.
 */
private fun tabsHidden(swap: Float, progress: Float, pageOpen: Boolean): Float {
    val hidden = smoothstep(0f, SwapTabsGone, swap)
    return if (pageOpen || swap <= 0f) hidden else maxOf(hidden, smoothstep(0f, 0.2f, progress))
}

/** Between which points of it the back bar's button and name fade in. */
private const val SwapBackStart = 0.35f
private const val SwapBackShown = 0.85f

/**
 * How far what is on the bar slides as it changes face: the tabs off toward the start as a page
 * comes in from the end, and the back bar's row in behind them, the way the page itself moves.
 */
private val SwapSlide = 14.dp

/**
 * How much wider, on each side, the floating back bar would be at a fold of -1. As with
 * [DockedBounce], the spring that unfolds the bar runs under 0 by a few hundredths, so this comes
 * to a few dp.
 */
private val BackBarBounce = 90.dp

/**
 * The bar in back mode: a way out of a page, and the page's name.
 *
 * It folds as the page scrolls, down to a bubble in the corner, where the row of tabs would leave
 * the screen: a page is always to have its way out on show. What is left in the bubble is the back button, so the bubble is
 * still the way out: pressing it goes back, it does not bring the bar out first. The page's name
 * is what goes, and scrolling back up returns it.
 *
 * Laid out by hand because of where it starts: sized to what is on it and centred, which only its
 * own measurement can say. So one layout measures the row, sizes the surface around it or down
 * toward the bubble, and moves the row along with the surface's start edge, where the button is.
 *
 * It comes out of the row of tabs as a page opens, and goes back into it as the page closes
 * ([swap]). Its surface starts as that row's own, in the same place at the same size, and is
 * drawn in that one's stead from there to where this bar stands, so that the bar is seen to
 * change and not to be changed for another.
 */
@Composable
private fun BackGlassBar(
    title: String,
    onBack: () -> Unit,
    colors: GlassBottomBarColors,
    backdrop: Backdrop?,
    isBlurEnabled: Boolean,
    effects: com.elitedarkkaiser.redmagic.ui.GlassPrefs.Effects,
    /** How far the bar has folded. */
    collapse: BarCollapseState,
    /** False once its page has gone and it is on its way out: seen, and not to be pressed. */
    live: Boolean,
    /**
     * How far the bar has come from being the row of tabs: 0 to 1 as a page opens, and back as it
     * closes.
     */
    swap: () -> Float,
    /**
     * How wide the row of tabs is, in px, for this bar's surface to start from that row's. 0 until
     * that row has been laid out.
     */
    tabRowWidth: () -> Int,
    /** How far down, in px, that row's surface has gone with the scroll. */
    tabRowDown: Density.() -> Float,
    /** The page's on and off, which splits off the end of the bar. */
    power: BarPower
) {
    val frosted = backdrop != null && isBlurEnabled
    val containerColor = colors.glassWash(effects)
    val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
    val fold = remember(collapse, live) { BarFold({ collapse.progress }, away = !live) }
    // How far the bar is its own and no longer the row of tabs'.
    val across = { if (tabRowWidth() > 0) swap().coerceIn(0f, 1f) else 1f }
    // Where the bar's surface is, for the one it and its power button are drawn as together.
    val bar = remember { FloatArray(3) }
    val placed = remember { mutableIntStateOf(0) }

    Layout(
        modifier = Modifier
            .fillMaxWidth()
            .height(64.dp),
        content = {
            // The surface: a capsule at any size, so it needs no shape of its own for the fold.
            // While the power button is out, the two are one surface of glass and this is not drawn.
            Box(
                Modifier.graphicsLayer { alpha = 1f - power.joined }.then(if (frosted) {
                    Modifier.drawBackdrop(
                        backdrop = backdrop,
                        shape = { CircleShape },
                        effects = {
                            vibrancy()
                            blur(effects.blurRadiusDp.dp.toPx())
                            lens(
                                // Capped at the capsule's own radius, the way the docked bar
                                // caps it: past that the refraction shader's seam reaches into
                                // the band and shows up as diagonal wedges. The row of tabs has
                                // no cap, so where this is drawn for that row's surface it has
                                // none either, and is the same glass.
                                refractionHeight = lerp(
                                    effects.refractionHeightDp,
                                    minOf(effects.refractionHeightDp, 32f),
                                    across()
                                ).dp.toPx(),
                                refractionAmount = effects.refractionAmountDp.dp.toPx(),
                                depthEffect = effects.depthEffect,
                                chromaticAberration = effects.dispersion
                            )
                        },
                        highlight = { Highlight.Default },
                        shadow = {
                            Shadow.Default.copy(
                                color = Color.Black.copy(if (colors.isLightTheme) 0.06f else 0.12f)
                            )
                        },
                        onDrawSurface = { drawRect(containerColor) }
                    )
                } else {
                    Modifier.background(colors.container.copy(alpha = 0.94f), CircleShape)
                })
            )
            Row(
                // Sized to what is on it, not to the screen -- the way essentials' own toolbar
                // is, and the reason it reads as a floating control rather than as a bar bolted
                // to the bottom edge.
                modifier = Modifier.padding(horizontal = BackBarPadding),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BackBarButton(onBack, colors, fold)
                Text(
                    text = title,
                    color = colors.onSurface,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .graphicsLayer {
                            alpha = 1f - smoothstep(0f, BackTitleFadeEnd, fold.fraction)
                            compositingStrategy = CompositingStrategy.ModulateAlpha
                        }
                        .padding(horizontal = 12.dp)
                        // Bounded rather than free, at essentials' own limits: a floor so the bar
                        // is not a nub for a one-word page, and a ceiling so a long name cannot
                        // stretch it across the whole screen.
                        .widthIn(min = 100.dp, max = 250.dp)
                )
                // Balance the back button so the title is centered across the whole capsule.
                Spacer(Modifier.size(BackButtonSize))
            }
            // The whole bubble, where the button on it is a little smaller than it.
            Box(Modifier.layoutId(FoldedSlot)) { FoldedBarButton(fold, onClick = onBack) }
            if (power.showing) {
                BarPowerSurface(power, bar, placed, containerColor, colors, backdrop.takeIf { frosted }, effects,
                    Modifier.layoutId(PowerSurfaceSlot))
                BarPowerTouch(power, Modifier.layoutId(PowerTouchSlot).size(PowerSize))
            }
        }
    ) { measurables, constraints ->
        val slotWidth = constraints.maxWidth
        val slotHeight = constraints.maxHeight
        val margin = BarHorizontalPadding.roundToPx()
        val row = measurables[1].measure(
            Constraints(
                maxWidth = (slotWidth - margin * 2).coerceAtLeast(0),
                minHeight = slotHeight,
                maxHeight = slotHeight
            )
        )
        val lowered = fold.lowered
        val bubble = BubbleDiameter.roundToPx().toFloat()
        // Its own place. Out, the bar is as wide as what is on it and stands in the middle of the
        // screen. Folded, it is the bubble, standing in from the screen's end edge. Its end edge
        // gets there early, with its height; its start edge takes the whole fold, and brings the
        // button with it.
        val restStart = (slotWidth - row.width) / 2f
        val ownStart = lerp(restStart, slotWidth - margin - bubble, fold.fraction)
        val ownEnd = lerp(restStart + row.width, (slotWidth - margin).toFloat(), lowered)
        // The row of tabs' place: the middle of the screen, and as far down as the scroll has it.
        val tabsStart = (slotWidth - tabRowWidth()) / 2f
        val tabsEnd = tabsStart + tabRowWidth()
        // And where it is between the two.
        val into = across()
        val start = lerp(tabsStart, ownStart, into)
        val end = lerp(tabsEnd, ownEnd, into)
        // The bounce that ends an unfold: a little wider on both sides, and back. Its own, so
        // there is none of it where it is drawn for the row of tabs.
        val stretch = (-fold.progress()).coerceAtLeast(0f) * BackBarBounce.toPx() * into
        val width = (end - start + stretch * 2f).fastRoundToInt().coerceAtLeast(0)
        val height = lerp(slotHeight.toFloat(), lerp(slotHeight.toFloat(), bubble, lowered), into).fastRoundToInt()
        val down = (tabRowDown() * (1f - into)).fastRoundToInt()
        // The power button stands where the bar's end was, and the bar gives way to it.
        val powerOut = power.out
        val powerEnd = end + minOf(8.dp.toPx(), (slotWidth - margin - end).coerceAtLeast(0f))
        val barEnd = if (powerOut > 0f) {
            lerp(end + stretch, powerEnd - (PowerSize + 8.dp).toPx(), powerOut) -
                power.press.shove * 3.4.dp.toPx() * powerOut.coerceAtMost(1f)
        } else end + stretch
        bar[0] = start - stretch
        bar[1] = barEnd
        bar[2] = powerEnd
        // The surface reads the places from here, and has to be told that they have moved.
        placed.intValue = (bar[0] * 31f + bar[1] * 17f + bar[2] * 7f + height).toRawBits()
        val surface = measurables[0].measure(
            Constraints.fixed((width - (end + stretch - barEnd).fastRoundToInt()).coerceAtLeast(0), height)
        )
        val button = measurables.first { it.layoutId == FoldedSlot }.measure(Constraints())
        val joined = measurables.firstOrNull { it.layoutId == PowerSurfaceSlot }?.measure(
            Constraints.fixed(slotWidth, slotHeight + PowerRoom.roundToPx() * 2)
        )
        val touch = measurables.firstOrNull { it.layoutId == PowerTouchSlot }?.measure(Constraints())
        // The button stands a little in from the bar's start edge, and closes that up until it is
        // in the middle of the bubble.
        val closeUp = (BackBarPadding.toPx() - (bubble - BackButtonSize.toPx()) / 2f) * lowered
        // Between the two places the bar is not the width its own place would make it, and what
        // is on it keeps to the middle of the bar by half of the difference.
        val centring = ((end - start) - (ownEnd - ownStart)) / 2f
        layout(slotWidth, slotHeight) {
            surface.placeRelative(
                (end + stretch).fastRoundToInt() - width, (slotHeight - height) / 2 + down
            )
            joined?.place(0, -PowerRoom.roundToPx())
            // In a layer of its own, so that moving it is moving that and not drawing it again.
            row.placeRelativeWithLayer((start - closeUp + centring).fastRoundToInt(), 0) {
                // In from the end, as the page comes in from there, once the tabs have gone the
                // other way; and back out that way ahead of them.
                val shown = smoothstep(SwapBackStart, SwapBackShown, swap())
                alpha = shown
                translationX = SwapSlide.toPx() * (1f - shown) * if (isLtr) 1f else -1f
            }
            button.placeRelative(slotWidth - margin - button.width, (slotHeight - button.height) / 2)
            touch?.placeRelative(
                (powerEnd - touch.width).fastRoundToInt(), (slotHeight - touch.height) / 2
            )
        }
    }
}

private const val FoldedSlot = "folded"
private const val PowerSurfaceSlot = "powerSurface"
private const val PowerTouchSlot = "powerTouch"

private val PowerSize = 56.dp

/** Room over and under the bar for its power button to swell into. */
private val PowerRoom = 12.dp

/** The power button of a page's back bar: how far out it is, how far on, and the finger on it. */
@Stable
private class BarPower(val controls: GlassControls, val press: GlassPress, private val swap: () -> Float) {
    val travel = Animatable(0f, 0.001f)
    val lit = Animatable(0f, 0.001f)

    // Never further out than the bar is a back bar: the bar is handed back to the tabs whole.
    val out: Float get() = travel.value.coerceAtLeast(0f) * smoothstep(0f, 0.5f, swap())

    /** Anything of it is to be seen. A state of its own, which flips twice as it comes and goes. */
    val showing: Boolean by derivedStateOf { travel.value > 0.001f }

    /** Far enough out to be pressed. */
    val pressable: Boolean by derivedStateOf { travel.value > 0.8f }

    /** How far the bar and this are drawn as the one surface: all but the first moment. */
    val joined: Float get() = smoothstep(0f, 0.12f, out)
}

/**
 * The open page's power button. It comes out once the back bar is in place, and goes back in as
 * the bar folds or the page closes.
 */
@Composable
private fun rememberBarPower(
    controls: GlassControls,
    collapse: BarCollapseState,
    pageOpen: Boolean,
    swap: () -> Float
): BarPower {
    val press = rememberGlassPresses(1).first()
    val still = rememberStill()
    val swapNow by rememberUpdatedState(swap)
    val power = remember(controls, press) { BarPower(controls, press) { swapNow() } }
    val open by rememberUpdatedState(pageOpen)
    val wanted by remember(controls, collapse) {
        derivedStateOf { open && controls.power != null && controls.fan == null &&
            swap() > 0.98f && collapse.target < 0.05f && collapse.progress < 0.3f }
    }
    LaunchedEffect(wanted) { power.travel.go(if (wanted) 1f else 0f, travelSpring(wanted), still()) }
    LaunchedEffect(controls.powerOn) {
        val to = if (controls.powerOn) 1f else 0f
        // Not seen changing on its way in: a page opens on the state it is in.
        if (power.showing) power.lit.go(to, spring(1f, 300f, 0.001f), still()) else power.lit.snapTo(to)
    }
    return power
}

/** The floating back bar and its power button as one surface, so the one can come out of the other. */
@Composable
private fun BarPowerSurface(
    power: BarPower,
    /** The bar's start edge, its end edge and the button's, in px. */
    bar: FloatArray,
    /** Changes when [bar] does. */
    placed: androidx.compose.runtime.IntState,
    fill: Color,
    colors: GlassBottomBarColors,
    backdrop: Backdrop?,
    effects: com.elitedarkkaiser.redmagic.ui.GlassPrefs.Effects,
    modifier: Modifier
) {
    val ink = remember(colors) { DropColors(colors) }
    val glyph = rememberGlyph(com.elitedarkkaiser.redmagic.ui.Icons.POWER, 22.sp)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val barFill = if (backdrop == null) colors.container else fill
    Box(
        modifier
            .graphicsLayer { alpha = power.joined }
            .meltingGlass(backdrop, effects) { size ->
                placed.intValue
                val e = power.out
                val high = size.height - PowerRoom.toPx() * 2f
                val merge = travelMerge(e).dp.toPx()
                fun x(at: Float) = if (rtl) size.width - at else at
                val wide = bar[1] - bar[0]
                val across = PowerSize.toPx() * (1f + GlassPress.Growth * power.press.grown) * travelScale(e)
                buildList {
                    if (across > 1f) add(GlassDrop(
                        x(bar[2] - PowerSize.toPx() / 2f), size.height / 2f, across, across,
                        lerp(28f, pressedCorner(56f), power.press.squish).dp.toPx() * travelScale(e),
                        ink.fill(power.lit.value), merge
                    ))
                    if (wide > 1f) add(GlassDrop(
                        x(bar[0] + wide / 2f), size.height / 2f, wide, high, high / 2f, barFill, merge
                    ))
                }
            }
            .drawBehind {
                placed.intValue
                val at = bar[2] - PowerSize.toPx() / 2f
                drawMiddle(glyph, if (rtl) size.width - at else at, size.height / 2f, ink.ink(power.lit.value),
                    travelContent(power.out) * if (power.controls.powerReady) 1f else 0.4f)
            }
    )
}

/** What a finger or a screen reader finds of the power button. */
@Composable
private fun BarPowerTouch(power: BarPower, modifier: Modifier) {
    val view = LocalView.current
    val controls = power.controls
    if (!power.pressable) {
        Spacer(modifier)
        return
    }
    Box(
        modifier
            .semantics {
                contentDescription = controls.power?.name.orEmpty()
                stateDescription = if (controls.powerOn) "On" else "Off"
            }
            .glassButton(power.press, if (controls.powerOn) "Turn off" else "Turn on",
                enabled = controls.powerReady) { toggle(controls, view) }
    )
}

/** The power button on the docked bar, which is the screen's own edge and has nothing to split from. */
@Composable
private fun DockedPower(power: BarPower, colors: GlassBottomBarColors) {
    val ink = remember(colors) { DropColors(colors) }
    val glyph = rememberGlyph(com.elitedarkkaiser.redmagic.ui.Icons.POWER, 19.sp)
    Box(
        Modifier
            .size(BackButtonSize)
            .drawBehind {
                val e = power.out
                if (e <= 0f) return@drawBehind
                val across = size.minDimension * (1f + GlassPress.Growth * power.press.grown) * travelScale(e)
                val corner = lerp(24f, 14f, power.press.squish).dp.toPx() * travelScale(e)
                drawRoundRect(
                    ink.fill(power.lit.value),
                    Offset((size.width - across) / 2f, (size.height - across) / 2f),
                    Size(across, across), CornerRadius(corner)
                )
                drawMiddle(glyph, size.width / 2f, size.height / 2f, ink.ink(power.lit.value),
                    travelContent(e) * if (power.controls.powerReady) 1f else 0.4f)
            }
    ) { BarPowerTouch(power, Modifier.size(BackButtonSize)) }
}

/**
 * The back bar's button: the arrow, on a disc that sets it apart from the surface it is on. The
 * disc goes as the bar folds, since what the bar folds down to is this button, and by then the
 * surface is its own.
 */
@Composable
private fun BackBarButton(onBack: () -> Unit, colors: GlassBottomBarColors, fold: BarFold) {
    Box(
        modifier = Modifier
            .size(BackButtonSize)
            .clip(CircleShape)
            .drawBehind {
                drawRect(
                    colors.background,
                    alpha = 1f - smoothstep(0f, BackDiscFadeEnd, fold.fraction)
                )
            }
            .semantics {
                contentDescription = "Back"
                // Folded, the bubble over this is the button a screen reader is told about, so
                // that there is one way back to find and not two. This one goes on taking
                // presses, since until the fold is done it is not yet under the bubble.
                //
                // On its way out, its page already gone, it is neither found nor pressed: there
                // is nothing left for it to go back from.
                if (fold.folded || fold.away) hideFromAccessibility()
            }
            .then(if (fold.away) Modifier else Modifier.clickable(onClick = onBack)),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = com.elitedarkkaiser.redmagic.ui.Icons.BACK,
            color = colors.accent,
            fontSize = 17.sp,
            fontFamily = faSolid(),
            lineHeight = 17.sp,
            textAlign = TextAlign.Center
        )
    }
}

/**
 * One edge of essentials' progressive blur (sameerasw/essentials, ProgressiveBlurModifier.kt):
 * what scrolls under the top edge or the bottom bar is blurred, strongest at the screen edge and
 * fading to sharp toward the middle, with essentials' tinted gradient over it.
 */
@Composable
private fun EdgeBlur(
    backdrop: Backdrop?,
    tint: Color,
    top: Boolean,
    height: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier
) {
    val fade = if (top) {
        androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Black, Color.Transparent))
    } else {
        androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Transparent, Color.Black))
    }
    val overlay = if (top) {
        androidx.compose.ui.graphics.Brush.verticalGradient(listOf(tint.copy(alpha = 0.65f), Color.Transparent))
    } else {
        androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Transparent, tint.copy(alpha = 0.65f)))
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
    ) {
        if (backdrop != null) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    // Offscreen so the mask below cuts the blurred band, not what is under it.
                    .graphicsLayer {
                        compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen
                    }
                    .drawWithContent {
                        drawContent()
                        drawRect(fade, blendMode = BlendMode.DstIn)
                    }
                    .drawBackdrop(
                        backdrop = backdrop,
                        shape = { androidx.compose.ui.graphics.RectangleShape },
                        effects = { blur(14.dp.toPx()) }
                    )
            )
        }
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(overlay)
        )
    }
}

/**
 * Back mode for the docked bar: the back button at the start and the page's name centred. A row
 * and no more: the surface under it is [DockedGlassBottomBar]'s, which is the one surface for the
 * row of tabs and for this, so that the bar stays where it is while what is on it changes. It
 * folds to a bubble with the back button left in it, as the floating one does ([BackGlassBar]).
 */
@Composable
private fun DockedBackGlassBar(
    title: String,
    onBack: () -> Unit,
    colors: GlassBottomBarColors,
    effects: com.elitedarkkaiser.redmagic.ui.GlassPrefs.Effects,
    /** How far the bar has folded. */
    collapse: BarCollapseState,
    /** False once its page has gone and it is on its way out: seen, and not to be pressed. */
    live: Boolean,
    /** How far the bar is this row and not the row of tabs: 0 to 1 as a page opens. */
    swap: () -> Float,
    /** The page's on and off, at the end of the bar. */
    power: BarPower
) {
    val corner = effects.dockedCornerDp.dp
    // Under the row, as in DockedGlassBottomBar: the bottom rounding, which is pushed off the
    // screen by the same translation, and the navigation inset.
    val sunk = corner + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
    val fold = remember(collapse, live) { BarFold({ collapse.progress }, away = !live) }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer { translationY = corner.toPx() }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    // What is on the bar rides its start edge as it folds, and the button, which
                    // stands in from that edge, closes up to it until it is in the middle of the
                    // bubble.
                    val bubble = BubbleDiameter.toPx()
                    val closeUp = DockedBackInset.toPx() - (bubble - BackButtonSize.toPx()) / 2f
                    val along = with(fold) { dockedStart(size.width) } - closeUp * fold.lowered
                    // In from the end, as the page comes in from there, once the tabs have gone
                    // the other way; and back out that way ahead of them.
                    val shown = smoothstep(SwapBackStart, SwapBackShown, swap())
                    alpha = shown
                    val across = along + SwapSlide.toPx() * (1f - shown)
                    translationX = if (isLtr) across else -across
                    // And up, to the bubble, which stands a little higher than the button does.
                    // On the bounce the bar rises, and what is on it rides half of that.
                    val buttonMiddle = DockedRowPadding.toPx() + BackButtonSize.toPx() / 2f
                    val bubbleMiddle = size.height - sunk.toPx() - DockedBubbleLift.toPx() - bubble / 2f
                    translationY = (bubbleMiddle - buttonMiddle) * fold.lowered -
                        with(fold) { rise() } / 2f
                }
                .padding(
                    start = DockedBackInset,
                    end = DockedBackInset,
                    top = DockedRowPadding,
                    bottom = DockedRowPadding + sunk
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BackBarButton(onBack, colors, fold)
            Text(
                text = title,
                color = colors.onSurface,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .weight(1f)
                    .graphicsLayer {
                        alpha = 1f - smoothstep(0f, BackTitleFadeEnd, fold.fraction)
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                    }
                    .padding(horizontal = 12.dp)
            )
            // The page's on and off, which also balances the back button so that the title is centred.
            DockedPower(power, colors)
        }
        // The whole bubble, where the button on it is a little smaller than it.
        FoldedBarButton(
            fold = fold,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = BarHorizontalPadding)
                // Lifted and not padded, which would count toward the size of the bar: this
                // bar is lower than the bubble stands, so the bubble's top is above its own.
                .offset(y = -(sunk + DockedBubbleLift)),
            onClick = onBack
        )
    }
}

/**
 * What the docked bar's surface is made of: glass, or the plain fill it has without, with corners
 * that round up to the bubble's as a page's back bar folds. The same for the row of tabs and for
 * that, which are one bar.
 */
private fun Modifier.dockedBarSurface(
    /** How far the corners have rounded up: 0 the bar's own, 1 the bubble's. */
    rounding: () -> Float,
    corner: Dp,
    colors: GlassBottomBarColors,
    backdrop: Backdrop?,
    frosted: Boolean,
    effects: com.elitedarkkaiser.redmagic.ui.GlassPrefs.Effects
): Modifier {
    // Uniform, not top-only, and this is the fix for the wedges that showed at both ends of the
    // bar. The refraction shader picks one corner radius for the whole shape and -- because it
    // tests the raw shader coordinate, which is never negative -- the one it picks is always the
    // bottom-right. The bar is pushed down by this radius so the bottom rounding is off the screen.
    val shape = RoundedCornerShape(corner)
    return if (frosted && backdrop != null) {
        // This is where "the docked bar does not look like liquid glass" came from. It had no lens
        // and no highlight -- 16dp of blur under a 0.55 tint, which is a sheet of frosted plastic:
        // nothing bends at the rim, nothing catches a light along the edge, and the tint was heavy
        // enough to bury what little was showing through.
        drawBackdrop(
            backdrop = backdrop,
            // Out, the bar's own corners. Folding, they round up to the bubble's as the bar comes
            // down to its height, so that it is a capsule by the time it is that low and a circle
            // at the end.
            shape = {
                val lowered = rounding()
                if (lowered == 0f) {
                    shape
                } else {
                    RoundedCornerShape(corner + (BubbleDiameter / 2 - corner) * lowered)
                }
            },
            effects = {
                vibrancy()
                blur(effects.blurRadiusDp.dp.toPx())
                lens(
                    // Capped at the corner radius. The shader's gradient field has a 45-degree
                    // discontinuity that starts one corner-radius in from each end; keeping the
                    // refracted band no deeper than that keeps the seam out of it. The floating
                    // bar needs no such cap because a capsule's radius is half its height, which
                    // puts the seam outside the shape entirely.
                    refractionHeight = minOf(
                        effects.refractionHeightDp,
                        effects.dockedCornerDp
                    ).dp.toPx(),
                    refractionAmount = effects.refractionAmountDp.dp.toPx(),
                    depthEffect = effects.depthEffect,
                    chromaticAberration = effects.dispersion
                )
            },
            highlight = { Highlight.Default },
            shadow = {
                Shadow.Default.copy(
                    color = Color.Black.copy(if (colors.isLightTheme) 0.06f else 0.12f)
                )
            },
            // Still tinted, just not opaquely: a bar is read against whatever scrolls under it,
            // and clear glass leaves the labels competing with the content.
            onDrawSurface = { drawRect(colors.glassWash(effects)) }
        )
    } else {
        // Drawn, where it used to be a clip and a fill, so that its corners can round up with the
        // fold without anything being composed again.
        drawBehind {
            val radius = (corner + (BubbleDiameter / 2 - corner) * rounding()).toPx()
            drawRoundRect(colors.container, cornerRadius = CornerRadius(radius))
        }
    }
}

/**
 * The floating bar: three things stacked in one slot, the surface, the tabs on it, and the pill
 * that marks the picked one. They are siblings and not one inside the other, because each leaves
 * the screen in its own time as the content scrolls (see [BarCascade]).
 *
 * In glass, the pill is a pane of its own over the tabs. It shows an accent-coloured copy of
 * whichever tab it is over, and swells under a finger. Without glass (blur
 * switched off in Settings, or an API below 33) the row draws a plain one behind the tab.
 */
@Composable
private fun FloatingGlassBottomBar(
    tabs: List<GlassBottomBarTab>,
    /** What each tab would have if they all had the same. */
    tabWidth: Dp,
    current: () -> Int,
    onPicked: (index: Int) -> Unit,
    cascade: BarCascade,
    /** How far down the bar has to go to be off the screen. */
    depth: Dp,
    /** Null for a bar without glass. */
    backdrop: Backdrop?,
    colors: GlassBottomBarColors,
    effects: com.elitedarkkaiser.redmagic.ui.GlassPrefs.Effects,
    /** A page is open over the tabs: nothing on the row is to be pressed. */
    away: Boolean = false,
    /**
     * A page's back bar is drawing the surface, in this one's place or on its way to or from it,
     * and this row is not to draw its own under it.
     */
    handedOff: () -> Boolean = { false }
) {
    val selection = rememberLiquidSelection(tabs.size, current)
    val openWidths = rememberOpenTabWidths(tabs, FloatingTabPadding)
    val slot = Modifier
        .width(tabWidth * tabs.size + FloatingBottomBarHorizontalPadding * 2)
        .height(64.dp)
    val dim = colors.onSurfaceVariant.copy(alpha = 0.75f)

    if (backdrop == null) {
        Box(slot) {
            Box(
                Modifier
                    .matchParentSize()
                    .lowered({ cascade.gone }) { depth.toPx() * cascade.sunk }
                    // Not drawn while a page's back bar is drawing it instead.
                    .graphicsLayer { alpha = if (handedOff()) 0f else 1f }
                    .background(colors.container.copy(alpha = 0.94f), CircleShape)
            )
            LiquidTabRow(
                tabs = tabs,
                selection = selection,
                openWidths = openWidths,
                padding = FloatingBottomBarHorizontalPadding,
                color = { lerp(dim, colors.accent, selection.open(it).coerceAtMost(1f)) },
                modifier = Modifier.matchParentSize(),
                cascade = cascade,
                onClick = if (away) null else onPicked,
                pill = colors.accent.copy(alpha = 0.22f),
                pillHeight = 56.dp
            )
        }
        return
    }

    val accentColor = colors.accent
    val containerColor = colors.glassWash(effects)
    val tabsBackdrop = rememberLayerBackdrop()
    val density = LocalDensity.current
    val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
    val animationScope = rememberCoroutineScope()

    var barWidthPx by remember { mutableIntStateOf(0) }
    val geometry = { density.tabGeometry(barWidthPx, FloatingBottomBarHorizontalPadding, openWidths) }

    // Along with a sliding finger, the whole bar gives a little.
    val offsetAnimation = remember { Animatable(0f) }
    val panelOffset by remember(density) {
        derivedStateOf {
            if (barWidthPx == 0) {
                0f
            } else {
                val fraction = (offsetAnimation.value / barWidthPx).fastCoerceIn(-1f, 1f)
                with(density) {
                    FloatingBottomBarHorizontalPadding.toPx() * fraction.sign * EaseOut.transform(abs(fraction))
                }
            }
        }
    }

    val press = remember(animationScope) { PillPress(animationScope) }
    val pressHighlight = remember(animationScope, selection, openWidths, isLtr) {
        PressHighlight { size ->
            val at = geometry()
            val middle = (at.pillStart(selection) + at.pillEnd(selection)) / 2f
            Offset((if (isLtr) middle else size.width - middle) + panelOffset, size.height / 2f)
        }
    }
    // Where the finger that has the pill came down, for how far it has pulled the bar.
    val fingerFrom = remember { floatArrayOf(Float.NaN) }
    val onFinger: (Float?) -> Unit = { x ->
        if (x == null) {
            if (!fingerFrom[0].isNaN()) {
                fingerFrom[0] = Float.NaN
                press.release()
                animationScope.launch { offsetAnimation.animateTo(0f, spring(1f, 300f, 0.5f)) }
            }
        } else {
            if (fingerFrom[0].isNaN()) {
                fingerFrom[0] = x
                press.press()
            }
            val pulled = x - fingerFrom[0]
            animationScope.launch { offsetAnimation.snapTo(pulled) }
        }
    }
    // Under a press the whole bar swells by the same few dp, whatever its size.
    val barSwell: Density.() -> Float = {
        if (barWidthPx > 0) lerp(1f, 1f + 16.dp.toPx() / barWidthPx, press.progress) else 1f
    }
    val fallWithPill: Density.() -> Float = {
        with(cascade) { fall(selection.picked) }
    }

    Box(slot.onSizeChanged { barWidthPx = it.width }, contentAlignment = Alignment.CenterStart) {
        Box(
            Modifier
                .matchParentSize()
                .lowered({ cascade.gone }) { depth.toPx() * cascade.sunk }
                .graphicsLayer {
                    translationX = panelOffset
                    // While a page's back bar is taking this one's place, or giving it back, the
                    // surface seen is that bar's, drawn where this one would be. Two panes of
                    // glass over the one spot would show as one that is twice as dark.
                    alpha = if (handedOff()) 0f else 1f
                }
                .drawBackdrop(
                    backdrop = backdrop,
                    shape = { CircleShape },
                    effects = {
                        vibrancy()
                        blur(effects.blurRadiusDp.dp.toPx())
                        lens(
                            refractionHeight = effects.refractionHeightDp.dp.toPx(),
                            refractionAmount = effects.refractionAmountDp.dp.toPx(),
                            depthEffect = effects.depthEffect,
                            chromaticAberration = effects.dispersion
                        )
                    },
                    highlight = { Highlight.Default },
                    shadow = {
                        Shadow.Default.copy(
                            color = Color.Black.copy(if (colors.isLightTheme) 0.06f else 0.12f)
                        )
                    },
                    layerBlock = {
                        val swell = barSwell()
                        scaleX = swell
                        scaleY = swell
                    },
                    onDrawSurface = { drawRect(containerColor) }
                )
                .then(pressHighlight.modifier { press.progress })
        )

        LiquidTabRow(
            tabs = tabs,
            selection = selection,
            openWidths = openWidths,
            padding = FloatingBottomBarHorizontalPadding,
            // One colour for every tab: the accent is the pill's, and what it shows is a copy.
            color = { dim },
            modifier = Modifier
                .matchParentSize()
                .graphicsLayer {
                    translationX = panelOffset
                    val swell = barSwell()
                    scaleX = swell
                    scaleY = swell
                },
            cascade = cascade,
            onClick = if (away) null else onPicked,
            onFinger = onFinger
        )

        // The copy the pill shows: every tab in accent, never seen itself and only recorded. It
        // goes down with the pill, so that the pill still has its tab in it on the way.
        LiquidTabRow(
            tabs = tabs,
            selection = selection,
            openWidths = openWidths,
            padding = FloatingBottomBarHorizontalPadding,
            color = { accentColor },
            modifier = Modifier
                .lowered({ cascade.gone }, fallWithPill)
                .semantics { invisibleToUser() }
                .alpha(0f)
                .layerBackdrop(tabsBackdrop)
                .graphicsLayer { translationX = panelOffset }
                .drawBackdrop(
                    backdrop = backdrop,
                    shape = { CircleShape },
                    effects = {
                        val progress = press.progress
                        vibrancy()
                        blur(effects.blurRadiusDp.dp.toPx())
                        lens(
                            refractionHeight = effects.refractionHeightDp.dp.toPx() * progress,
                            refractionAmount = effects.refractionAmountDp.dp.toPx() * progress,
                            depthEffect = effects.depthEffect,
                            chromaticAberration = effects.dispersion
                        )
                    },
                    highlight = { Highlight.Default.copy(alpha = press.progress) },
                    onDrawSurface = { drawRect(containerColor) }
                )
                .then(pressHighlight.modifier { press.progress })
                .fillMaxWidth()
                .height(56.dp),
            scale = { lerp(1f, 1.2f, press.progress) }
        )

        Box(
            Modifier
                .matchParentSize()
                // Measured and placed as it stretches, and not scaled, so that its ends stay round
                // and its glass shows what is really behind it.
                .layout { measurable, constraints ->
                    val at = tabGeometry(constraints.maxWidth, FloatingBottomBarHorizontalPadding, openWidths)
                    val from = at.pillStart(selection).fastRoundToInt()
                    val to = at.pillEnd(selection).fastRoundToInt()
                    val high = pillHeight(at, selection, 56.dp).fastRoundToInt()
                    val placeable = measurable.measure(Constraints.fixed((to - from).coerceAtLeast(0), high))
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        if (!cascade.gone) {
                            val x = if (isLtr) from else constraints.maxWidth - to
                            placeable.place(
                                x + panelOffset.fastRoundToInt(),
                                (constraints.maxHeight - high) / 2 + fallWithPill().fastRoundToInt()
                            )
                        }
                    }
                }
                .graphicsLayer { alpha = cascade.shown(selection.picked) }
                .drawBackdrop(
                    backdrop = rememberCombinedBackdrop(backdrop, tabsBackdrop),
                    shape = { CircleShape },
                    effects = {
                        // Bends what is under it while a finger has it, and while it is on its way.
                        val bend = maxOf(
                            press.progress,
                            geometry().stretch(selection).coerceAtMost(1f) * 0.7f
                        )
                        lens(10.dp.toPx() * bend, 14.dp.toPx() * bend, true)
                    },
                    highlight = { Highlight.Default.copy(alpha = press.progress) },
                    shadow = { Shadow(alpha = press.progress) },
                    innerShadow = {
                        InnerShadow(
                            radius = 8.dp * press.progress,
                            alpha = press.progress
                        )
                    },
                    layerBlock = {
                        // By the same few dp however far it is stretched, and not by the same part.
                        val rest = openWidths[selection.picked] / size.width.coerceAtLeast(1f)
                        scaleX = 1f + (press.scaleX - 1f) * rest.coerceAtMost(1f)
                        scaleY = press.scaleY
                    },
                    onDrawSurface = {
                        val progress = press.progress
                        // Accent-tinted rather than the neutral white/black wash it was. This
                        // pill is the only thing on the bar that marks the selection, and a
                        // 10% white wash over a blurred dark surface is a change you have to
                        // go looking for -- which is exactly what was reported.
                        drawRect(
                            color = accentColor.copy(alpha = if (colors.isLightTheme) 0.20f else 0.26f),
                            alpha = 1f - progress
                        )
                        drawRect(Color.Black.copy(alpha = 0.03f * progress))
                    }
                )
        )
    }
}

/**
 * While a page's back bar is folded, the bubble that is left of it is the back button, grown to
 * the size of the bubble. It takes over at the moment the bar counts as folded ([BarFold.folded]).
 */
@Composable
private fun FoldedBarButton(
    fold: BarFold,
    /** Where in the bar's slot the bubble is. */
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    if (!fold.folded || fold.away) return
    Box(
        modifier
            .size(BubbleDiameter)
            .clip(CircleShape)
            .semantics { contentDescription = "Back" }
            .clickable(
                interactionSource = null,
                indication = null,
                onClickLabel = "Go back",
                role = Role.Button,
                onClick = onClick
            )
    )
}

/** The icon face, resolved once per composition tree. */
@Composable
internal fun faSolid(): FontFamily = remember {
    FontFamily(Font(com.elitedarkkaiser.redmagic.R.font.fa_solid_900))
}

/** The pill under a finger: how far it is pressed, and how much it has swelled. */
@Stable
private class PillPress(private val scope: CoroutineScope) {
    private val pressed = Animatable(0f, 0.001f)
    private val wide = Animatable(1f, 0.001f)
    private val high = Animatable(1f, 0.001f)

    val progress: Float get() = pressed.value
    val scaleX: Float get() = wide.value
    val scaleY: Float get() = high.value

    fun press() = go(1f, PressedScale)
    fun release() = go(0f, 1f)

    private fun go(progress: Float, scale: Float) {
        scope.launch { pressed.animateTo(progress, spring(1f, 1000f, 0.001f)) }
        scope.launch { wide.animateTo(scale, spring(0.6f, 250f, 0.001f)) }
        scope.launch { high.animateTo(scale, spring(0.7f, 250f, 0.001f)) }
    }

    private companion object {
        const val PressedScale = 78f / 56f
    }
}

/** The light on the bar around the pill while a finger has it. [position] is the light's middle. */
@SuppressLint("NewApi")
private class PressHighlight(private val position: (size: Size) -> Offset) {
    private val shader = RuntimeShader(
        """
        layout(color) uniform half4 color;
        uniform float radius;
        uniform float2 position;

        half4 main(float2 coord) {
            float dist = distance(coord, position);
            float intensity = smoothstep(radius, radius * 0.5, dist);
            return color * intensity;
        }"""
    )

    fun modifier(pressed: () -> Float): Modifier = Modifier.drawWithContent {
        val progress = pressed()
        if (progress > 0f) {
            drawRect(
                Color.White.copy(0.06f * progress),
                blendMode = BlendMode.Plus
            )
            shader.apply {
                val position = position(size)
                setColorUniform("color", Color.White.copy(0.12f * progress).toArgb())
                setFloatUniform("radius", size.minDimension * 1.2f)
                setFloatUniform(
                    "position",
                    position.x.fastCoerceIn(0f, size.width),
                    position.y.fastCoerceIn(0f, size.height)
                )
            }
            drawRect(
                ShaderBrush(shader),
                blendMode = BlendMode.Plus
            )
        }
        drawContent()
    }
}

/**
 * The docked navigation bar, ported from Gio470/Bus-tracker's AxManager (AxActivity.BottomBar):
 * full width and seated on the bottom edge.
 *
 * The surface and the row of tabs are siblings in one slot, since each leaves the screen in its own
 * time as the content scrolls (see [BarCascade]). The surface is also a page's back bar's (see
 * [DockedBackGlassBar]).
 */
@Composable
private fun DockedGlassBottomBar(
    tabs: List<GlassBottomBarTab>,
    current: () -> Int,
    onPicked: (Int) -> Unit,
    colors: GlassBottomBarColors,
    backdrop: Backdrop?,
    isBlurEnabled: Boolean,
    effects: com.elitedarkkaiser.redmagic.ui.GlassPrefs.Effects,
    collapse: BarCollapseState,
    cascade: BarCascade,
    /** A page is open over the tabs: nothing on the row is to be pressed. */
    away: Boolean = false,
    /** How far the bar is a page's back row and not this one: 0 to 1 as a page opens. */
    swap: () -> Float = { 0f }
) {
    val frosted = backdrop != null && isBlurEnabled
    val corner = effects.dockedCornerDp.dp
    // What of the bar is under its row of tabs: the bottom rounding, which is pushed off the
    // screen, and the gesture inset, so the row sits above the home indicator rather than under
    // it -- the floating bar takes the same inset as bottom padding.
    val sunk = corner + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
    val selection = rememberLiquidSelection(tabs.size, current)
    val openWidths = rememberOpenTabWidths(tabs, DockedTabPadding)
    val fold = remember(collapse) { BarFold({ collapse.progress }) }
    // Far enough from the accent to read as the ones not picked: 0.7 was not.
    val dim = colors.onSurfaceVariant.copy(alpha = 0.45f)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer { translationY = corner.toPx() }
    ) {
        Box(
            Modifier
                .matchParentSize()
                .dockedPlacement(fold, cascade, sunk, away, swap)
                .dockedBarSurface(
                    { fold.lowered * swap().coerceIn(0f, 1f) },
                    corner, colors, backdrop, frosted, effects
                )
        )
        LiquidTabRow(
            tabs = tabs,
            selection = selection,
            openWidths = openWidths,
            padding = DockedEndPadding,
            color = { lerp(dim, colors.accent, selection.open(it).coerceAtMost(1f)) },
            modifier = Modifier
                .padding(bottom = sunk)
                .fillMaxWidth()
                .height(DockedRowHeight)
                .graphicsLayer {
                    // Off toward the start as a page comes in from the end, and back the same
                    // way: the row moves the way the page over it does.
                    val gone = tabsHidden(swap(), collapse.progress, away)
                    alpha = 1f - gone
                    translationX = -SwapSlide.toPx() * gone * if (isLtr) 1f else -1f
                },
            cascade = cascade,
            onClick = if (away) null else onPicked,
            pill = colors.accent.copy(alpha = 0.26f),
            pillHeight = DockedPillHeight
        )
    }
}

/**
 * Keeps the bar on the screen while a screen reader is exploring it by touch. Gone, the tabs are
 * gone for the reader too, and it is the scroll that brings them back, which there is a different
 * and slower thing.
 */
@Composable
private fun HoldForScreenReader(collapse: BarCollapseState) {
    val context = LocalContext.current
    DisposableEffect(collapse, context) {
        val manager = context.getSystemService(android.view.accessibility.AccessibilityManager::class.java)
        val listener = android.view.accessibility.AccessibilityManager.TouchExplorationStateChangeListener {
            collapse.held = it
        }
        collapse.held = manager?.isTouchExplorationEnabled == true
        manager?.addTouchExplorationStateChangeListener(listener)
        onDispose { manager?.removeTouchExplorationStateChangeListener(listener) }
    }
}
