package com.elitedarkkaiser.redmagic.ui.glassbar

// The Glass playground's picture: real glass over a small scene, drawn with the values as they are
// set. The pieces that split are MaterialGlass's idea, modified for Redmagic Tools:
// https://github.com/Rahkeen/MaterialGlass
// Copyright (c) 2026 Rikin Marfatia. MIT License: see assets/MATERIAL_GLASS_LICENSE.txt.

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import com.elitedarkkaiser.redmagic.ui.GlassPrefs
import com.elitedarkkaiser.redmagic.ui.Icons
import com.elitedarkkaiser.redmagic.ui.LeftColor
import com.elitedarkkaiser.redmagic.ui.M3
import com.elitedarkkaiser.redmagic.ui.RightColor
import com.elitedarkkaiser.redmagic.ui.glassInk
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur

/** [menu] shows the floating trigger menu, and otherwise it is buttons that split and join. */
@Composable
internal fun GlassSample(m3: M3, menu: Boolean) {
    val ink = remember(m3.primary, m3.surface, m3.onSurface) { glassInk(m3) }
    val scene = rememberLayerBackdrop()
    val backdrop = if (GlassPrefs.on) scene else null
    Box(Modifier.fillMaxWidth().height(172.dp).clip(RoundedCornerShape(20.dp))) {
        Scene(m3, Modifier.fillMaxSize().layerBackdrop(scene))
        if (menu) MenuSample(m3, ink, backdrop) else ButtonSample(ink, backdrop)
    }
}

/** Enough colour and edges to see glass bend and blur. */
@Composable
private fun Scene(m3: M3, modifier: Modifier) = Canvas(modifier) {
    val ink = Color(m3.onSurface)
    drawRect(Brush.linearGradient(listOf(Color(m3.primaryContainer), Color(m3.surfaceContainerHighest),
        Color(m3.tertiaryContainer)), Offset.Zero, Offset(size.width, size.height)))
    val step = 22.dp.toPx()
    var y = 16.dp.toPx()
    var row = 0
    while (y < size.height) {
        val wide = size.width * (0.35f + 0.17f * ((row * 7) % 4))
        drawRoundRect(ink.copy(alpha = 0.32f), Offset(16.dp.toPx(), y), Size(wide, 7.dp.toPx()), CornerRadius(4.dp.toPx()))
        y += step
        row++
    }
    drawCircle(Color(m3.primary), 30.dp.toPx(), Offset(size.width * 0.24f, size.height * 0.42f))
    drawCircle(Color(m3.tertiary), 40.dp.toPx(), Offset(size.width * 0.78f, size.height * 0.66f))
}

@Composable
private fun BoxScope.ButtonSample(ink: DropColors, backdrop: Backdrop?) {
    val still = rememberStill()
    var split by remember { mutableStateOf(true) }
    val out = remember { Animatable(1f, 0.001f) }
    LaunchedEffect(split) { out.go(if (split) 1f else 0f, travelSpring(split), still()) }
    val presses = rememberGlassPresses(3)
    val glyphs = listOf(Icons.MINUS, Icons.POWER, Icons.PLUS).map { rememberGlyph(it, 20.sp) }
    Box(
        Modifier
            .fillMaxSize()
            .meltingGlass(backdrop, GlassPrefs.now) { size ->
                val e = out.value
                val y = size.height / 2f
                val merge = travelMerge(e).dp.toPx()
                fun piece(i: Int, x: Float, wide: Float, scale: Float, tint: Color): GlassDrop {
                    val press = presses[i]
                    val grown = (1f + GlassPress.Growth * press.grown) * scale
                    return GlassDrop(size.width / 2f + x.dp.toPx(), y, wide.dp.toPx() * grown, 64.dp.toPx() * grown,
                        lerp(32f, 16f, press.squish).dp.toPx() * scale, tint, merge)
                }
                val side = travelScale(e)
                listOf(piece(0, -SampleReach * e, 64f, side, ink.fill(0f)), piece(1, 0f, 96f, 1f, ink.fill(1f)),
                    piece(2, SampleReach * e, 64f, side, ink.fill(0f))).filter { it.width > 1f }
            }
            .drawBehind {
                val shown = travelContent(out.value)
                val y = size.height / 2f
                drawMiddle(glyphs[0], size.width / 2f - SampleReach.dp.toPx(), y, ink.ink(0f), shown)
                drawMiddle(glyphs[1], size.width / 2f, y, ink.ink(1f))
                drawMiddle(glyphs[2], size.width / 2f + SampleReach.dp.toPx(), y, ink.ink(0f), shown)
            }
    )
    Box(Modifier.align(Alignment.Center).size(96.dp, 64.dp)
        .semantics { contentDescription = "Sample button" }
        .glassButton(presses[1], if (split) "Join" else "Split") { split = !split })
    if (split) listOf(0 to -SampleReach, 2 to SampleReach).forEach { (i, x) ->
        // Only to be pressed and seen to swell.
        Box(Modifier.align(Alignment.Center).offset(x.dp).size(64.dp)
            .semantics { contentDescription = "Sample button" }
            .glassButton(presses[i], "Press") {})
    }
}

/** From the middle button's middle to that of the one beside it, in dp. */
private const val SampleReach = 90f

@Composable
private fun BoxScope.MenuSample(m3: M3, ink: DropColors, backdrop: Backdrop?) {
    val effects = GlassPrefs.now
    val fill = Color(m3.surfaceContainerHigh)
    val shape = RoundedCornerShape(24.dp)
    var tab by remember { mutableIntStateOf(0) }
    Column(
        Modifier
            .align(Alignment.TopCenter)
            .padding(top = 18.dp)
            .width(248.dp)
            .then(if (backdrop == null) Modifier.drawBehind { drawRoundRect(fill, cornerRadius = CornerRadius(24.dp.toPx())) }
            else Modifier.drawBackdrop(
                backdrop, shape = { shape },
                effects = { if (effects.menuBlurDp > 0f) blur(effects.menuBlurDp.dp.toPx()) },
                highlight = null, shadow = null,
                onDrawSurface = { drawRect(fill.copy(alpha = effects.menuTint)) }
            ))
            .padding(10.dp)
    ) {
        GlassRow(listOf("Place" to Icons.DROP_POSITION, "Triggers" to Icons.TRIGGERS, "Options" to Icons.CONFIGURE)
            .mapIndexed { i, (name, glyph) ->
                GlassItem(name, glyph, name, tab == i, weight = if (tab == i) 2.4f else 1f, choice = true) { tab = i }
            }, ink)
    }
    val names = listOf(rememberLabel("L", 17.sp), rememberLabel("R", 17.sp))
    Canvas(Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp).size(200.dp, 56.dp)) {
        val reach = 26.dp.toPx()
        listOf(LeftColor, RightColor).forEachIndexed { i, color ->
            val at = Offset(if (i == 0) reach + 4.dp.toPx() else size.width - reach - 4.dp.toPx(), size.height / 2f)
            if (backdrop == null) drawCircle(color.copy(alpha = 0.78f), reach, at)
            else drawCircle(Brush.radialGradient(0.25f to color.copy(alpha = effects.markerTint * 0.49f),
                1f to color.copy(alpha = effects.markerTint), center = at, radius = reach), reach, at)
            drawCircle(Color.White, reach, at, style = Stroke(2.dp.toPx()), alpha = if (backdrop == null) 1f else 0.7f)
            drawMiddle(names[i], at.x, at.y, Color.White)
        }
    }
}
