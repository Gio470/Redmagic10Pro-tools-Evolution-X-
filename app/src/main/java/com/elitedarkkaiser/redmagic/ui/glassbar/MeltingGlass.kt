package com.elitedarkkaiser.redmagic.ui.glassbar

// Pieces of glass that split apart and run together like drops, and the springs they are pressed on.
//
// The shader and the press motion are ported from MaterialGlass, modified for Redmagic Tools:
//   https://github.com/Rahkeen/MaterialGlass (glass/GlassShader.kt, components/PressSpring.kt)
//   Copyright (c) 2026 Rikin Marfatia. MIT License: see assets/MATERIAL_GLASS_LICENSE.txt.
// What is behind the glass comes from this app's own backdrop, the one its bars are drawn with.

import android.annotation.SuppressLint
import android.graphics.RenderEffect
import android.graphics.Shader
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.elitedarkkaiser.redmagic.ui.GlassPrefs
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.effect
import com.kyant.backdrop.effects.vibrancy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** The most pieces one surface can hold: the size of the shader's arrays. */
private const val MaxDrops = 8

/** One piece of glass, in px from the top left of the surface it is on. [x] and [y] are its middle. */
internal class GlassDrop(
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    /** Top left, top right, bottom right, bottom left. */
    val radii: FloatArray,
    /** Its colour, and in the alpha how much of it is on the glass. */
    val tint: Color,
    /** How far it reaches to run together with the piece next to it. 0 at rest. */
    val merge: Float = 0f
)

internal fun GlassDrop(
    x: Float, y: Float, width: Float, height: Float, radius: Float, tint: Color, merge: Float = 0f
) = GlassDrop(x, y, width, height, floatArrayOf(radius, radius, radius, radius), tint, merge)

/** How rounded a piece's edge is: how far in from the rim it goes, and how high it rises, in dp. */
internal enum class GlassEdge(val width: Float, val rise: Float) {
    Button(12f, 4f), Large(14f, 4.5f), Small(9f, 3.25f)
}

/**
 * Draws [drops] as one surface of glass over [backdrop]: they are one shape to the light, so where
 * two come close they join. Without a backdrop they are plain fills.
 *
 * [drops] is read as the surface is drawn and not in composition. It is called only when something
 * it reads has moved, so a surface at rest costs what any of the app's glass does.
 */
@SuppressLint("NewApi")
internal fun Modifier.meltingGlass(
    backdrop: Backdrop?,
    effects: GlassPrefs.Effects,
    edge: GlassEdge = GlassEdge.Button,
    drops: Density.(Size) -> List<GlassDrop>
): Modifier = if (backdrop == null) {
    drawBehind {
        drops(size).forEach { drop ->
            if (drop.width <= 0f || drop.height <= 0f) return@forEach
            val most = minOf(drop.width, drop.height) / 2f
            fun corner(i: Int) = CornerRadius(drop.radii[i].coerceIn(0f, most))
            drawPath(Path().apply {
                addRoundRect(RoundRect(
                    Rect(drop.x - drop.width / 2f, drop.y - drop.height / 2f,
                        drop.x + drop.width / 2f, drop.y + drop.height / 2f),
                    corner(0), corner(1), corner(2), corner(3)
                ))
            }, drop.tint.copy(alpha = 1f))
        }
    }
} else {
    drawBackdrop(
        backdrop = backdrop,
        shape = { RectangleShape },
        effects = effects@{
            // Before anything can return: the library runs this once with no size yet, and what is
            // read in that run is all it watches. Reading nothing, the glass would never move.
            val sized = size.isSpecified && size.minDimension > 0f
            val pieces = drops(if (sized) size else Size.Zero).take(MaxDrops)
            if (!sized) return@effects
            vibrancy()
            val blur = effects.blurRadiusDp.dp.toPx()
            if (blur > 0f) effect(RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP))

            val centers = FloatArray(MaxDrops * 2)
            val halves = FloatArray(MaxDrops * 2)
            val radii = FloatArray(MaxDrops * 4)
            val tints = FloatArray(MaxDrops * 4)
            val merges = FloatArray(MaxDrops)
            pieces.forEachIndexed { i, drop ->
                centers[i * 2] = drop.x
                centers[i * 2 + 1] = drop.y
                halves[i * 2] = drop.width / 2f
                halves[i * 2 + 1] = drop.height / 2f
                drop.radii.copyInto(radii, i * 4)
                tints[i * 4] = drop.tint.red
                tints[i * 4 + 1] = drop.tint.green
                tints[i * 4 + 2] = drop.tint.blue
                tints[i * 4 + 3] = drop.tint.alpha
                merges[i] = drop.merge
            }
            // The look follows the Glass playground: at its defaults these come to MaterialGlass's
            // own numbers.
            val thickness = effects.refractionHeightDp / 24f
            val bend = effects.refractionAmountDp / 24f
            val shader = obtainRuntimeShader("MeltingGlass", MeltingGlassShader)
            shader.setIntUniform("count", pieces.size)
            shader.setFloatUniform("centers", centers)
            shader.setFloatUniform("halfSizes", halves)
            shader.setFloatUniform("cornerRadii", radii)
            shader.setFloatUniform("tints", tints)
            shader.setFloatUniform("mergeRadii", merges)
            shader.setFloatUniform("bevelWidth", (edge.width * thickness).dp.toPx().coerceAtLeast(1f))
            shader.setFloatUniform("extrusion", (edge.rise * thickness).dp.toPx())
            shader.setFloatUniform("glow", effects.edgeLight)
            shader.setFloatUniform("strength", (33f * bend).dp.toPx())
            shader.setFloatUniform("extent", size.width, size.height)
            shader.setFloatUniform("aberration", if (effects.dispersion) (11f * bend).dp.toPx() else 0f)
            effect(RenderEffect.createRuntimeShaderEffect(shader, "background"))
        },
        // The shader draws its own light along each piece's edge. These would go round the surface.
        highlight = null,
        shadow = null
    )
}

/** AGSL. The distances are positive inside a piece, 0 on its edge and negative outside. */
private val DropScene = """
    uniform int count;
    uniform float2 centers[$MaxDrops];
    uniform float2 halfSizes[$MaxDrops];
    uniform float4 cornerRadii[$MaxDrops];
    uniform float4 tints[$MaxDrops];
    uniform float mergeRadii[$MaxDrops];

    uniform float extrusion;
    uniform float bevelWidth;
    uniform float glow;

    const float eps = 2.0;

    float sdRoundedRect(float2 p, float2 halfSize, float4 radii) {
        float2 side = p.x > 0.0 ? radii.yz : radii.xw;
        float cornerRadius = p.y > 0.0 ? side.y : side.x;
        cornerRadius = clamp(cornerRadius, 0.0, min(halfSize.x, halfSize.y));
        float2 q = abs(p) - halfSize + cornerRadius;
        return -(length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - cornerRadius);
    }

    float smoothUnion(float a, float b, float k) {
        if (k <= 0.0) {
            return max(a, b);
        }
        float h = clamp(0.5 + 0.5 * (a - b) / k, 0.0, 1.0);
        return mix(b, a, h) + k * h * (1.0 - h);
    }

    // Each piece joins with the larger of its own reach and that of the one nearest this point.
    float sceneSDF(float2 point) {
        float d = -1.0e5;
        float nearest = -1.0e5;
        float nearestMerge = 0.0;
        for (int i = 0; i < $MaxDrops; i++) {
            if (i >= count) break;
            float di = sdRoundedRect(point - centers[i], halfSizes[i], cornerRadii[i]);
            float merge = mergeRadii[i];
            d = smoothUnion(d, di, max(merge, nearestMerge));
            if (di > nearest) {
                nearest = di;
                nearestMerge = merge;
            }
        }
        return d;
    }

    // The same, mixing the colours of pieces that join by as much as it joins them.
    float sceneSDFTint(float2 point, out float4 tint) {
        float d = -1.0e5;
        float nearest = -1.0e5;
        float nearestMerge = 0.0;
        tint = float4(0.0);
        for (int i = 0; i < $MaxDrops; i++) {
            if (i >= count) break;
            float di = sdRoundedRect(point - centers[i], halfSizes[i], cornerRadii[i]);
            float merge = mergeRadii[i];
            float k = max(merge, nearestMerge);
            float h = k <= 0.0
                ? (d > di ? 1.0 : 0.0)
                : clamp(0.5 + 0.5 * (d - di) / k, 0.0, 1.0);
            tint = mix(tints[i], tint, h);
            d = smoothUnion(d, di, k);
            if (di > nearest) {
                nearest = di;
                nearestMerge = merge;
            }
        }
        return d;
    }

    float sceneHeight(float2 point) {
        float t = clamp(sceneSDF(point) / bevelWidth, 0.0, 1.0);
        return extrusion * sqrt(1.0 - (1.0 - t) * (1.0 - t));
    }

    float3 sceneNormal(float2 point) {
        float hL = sceneHeight(point - float2(eps, 0.0));
        float hR = sceneHeight(point + float2(eps, 0.0));
        float hD = sceneHeight(point - float2(0.0, eps));
        float hU = sceneHeight(point + float2(0.0, eps));
        return normalize(float3(hL - hR, hD - hU, 2.0 * eps));
    }
"""

internal val MeltingGlassShader: String = """
    uniform shader background;
    uniform float strength;
    uniform float2 extent;
    uniform float aberration;
    $DropScene
    half4 main(float2 point) {
        float4 tint;
        float d = sceneSDFTint(point, tint);
        float mask = smoothstep(-1.0, 1.0, d);
        if (mask <= 0.0) {
            return half4(0.0);
        }

        // Past the rounded edge the glass is flat, which is most of a big piece.
        if (d > bevelWidth + eps) {
            half3 seen = background.eval(point).rgb;
            return half4(mix(seen, half3(tint.rgb), half(tint.a)), 1.0);
        }

        float3 n = sceneNormal(point);
        float2 bent = refract(float3(0.0, 0.0, 1.0), n, 1.0 / 1.5).xy;
        float2 offset = bent * strength;
        float2 fringe = bent * aberration;
        // Strong settings bend further than the surface goes, and past it there is no page to see.
        float2 last = extent - 0.5;
        half r = background.eval(clamp(point + offset + fringe, float2(0.5), last)).r;
        half g = background.eval(clamp(point + offset, float2(0.5), last)).g;
        half b = background.eval(clamp(point + offset - fringe, float2(0.5), last)).b;
        half3 tinted = mix(half3(r, g, b), half3(tint.rgb), half(tint.a));

        // Light along the edge from the top left, and from the bottom right.
        float2 rimDir = normalize(n.xy + float2(1e-5, 0.0));
        float axis = abs(dot(rimDir, float2(0.70710678, 0.70710678)));
        float rim = glow * (1.0 - n.z) * (0.15 + 0.85 * axis * axis * axis * axis);
        half3 lit = clamp(tinted + half3(half(rim)), half3(0.0), half3(1.0));
        return half4(lit, 1.0) * half(mask);
    }
""".trimIndent()

// ---- Clear glass --------------------------------------------------------------------------------

/**
 * The same pieces where there is no picture to bend: a window that floats over another app, and
 * the controls on a page, which are themselves part of the picture. They are clear coloured glass
 * with the light on their edges, and what is under them shows through.
 */
private val OverlayGlassShader = """
    $DropScene

    half4 main(float2 point) {
        float4 tint;
        float d = sceneSDFTint(point, tint);
        float mask = smoothstep(-1.0, 1.0, d);
        if (mask <= 0.0) {
            return half4(0.0);
        }
        float light = 0.0;
        if (d <= bevelWidth + eps) {
            float3 n = sceneNormal(point);
            float2 rimDir = normalize(n.xy + float2(1e-5, 0.0));
            float axis = abs(dot(rimDir, float2(0.70710678, 0.70710678)));
            light = clamp(glow * (1.0 - n.z) * (0.2 + 0.8 * axis * axis * axis * axis), 0.0, 1.0);
        }
        // White light laid over the colour, which is itself only partly there.
        half3 lit = half3(tint.rgb * tint.a * (1.0 - light) + light);
        return half4(lit, half(tint.a + light * (1.0 - tint.a))) * half(mask);
    }
""".trimIndent()

/**
 * Draws pieces of clear glass on any canvas: flat and solid while Liquid glass is off, and plain
 * see-through fills where the canvas cannot take a shader. There is one for the whole app, since
 * making one compiles the shader, and what is recorded with it keeps the values it had then.
 */
internal object GlassPen {
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private val plain = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private val path = android.graphics.Path()
    private val shader: Any? by lazy(LazyThreadSafetyMode.NONE) {
        if (isGlassBlurSupported()) runCatching { android.graphics.RuntimeShader(OverlayGlassShader) }.getOrNull()
        else null
    }
    private val centers = FloatArray(MaxDrops * 2)
    private val halves = FloatArray(MaxDrops * 2)
    private val radii = FloatArray(MaxDrops * 4)
    private val tints = FloatArray(MaxDrops * 4)
    private val merges = FloatArray(MaxDrops)

    @SuppressLint("NewApi")
    fun draw(
        canvas: android.graphics.Canvas, width: Float, height: Float, density: Float,
        pieces: List<GlassDrop>, alpha: Float = 1f
    ) {
        // Read whichever way it is drawn, so that what watches this is told of both.
        val effects = GlassPrefs.now
        val glass = if (GlassPrefs.on && canvas.isHardwareAccelerated)
            shader as? android.graphics.RuntimeShader else null
        if (glass == null) {
            pieces.forEach { drop ->
                val most = minOf(drop.width, drop.height) / 2f
                if (most <= 0f) return@forEach
                path.rewind()
                path.addRoundRect(
                    drop.x - drop.width / 2f, drop.y - drop.height / 2f,
                    drop.x + drop.width / 2f, drop.y + drop.height / 2f,
                    FloatArray(8) { drop.radii[it / 2].coerceIn(0f, most) }, android.graphics.Path.Direction.CW
                )
                plain.color = drop.tint.toArgb()
                plain.alpha = (plain.alpha * alpha).toInt().coerceIn(0, 255)
                canvas.drawPath(path, plain)
            }
            return
        }
        val count = minOf(pieces.size, MaxDrops)
        for (i in 0 until count) {
            val drop = pieces[i]
            centers[i * 2] = drop.x
            centers[i * 2 + 1] = drop.y
            halves[i * 2] = drop.width / 2f
            halves[i * 2 + 1] = drop.height / 2f
            drop.radii.copyInto(radii, i * 4)
            tints[i * 4] = drop.tint.red
            tints[i * 4 + 1] = drop.tint.green
            tints[i * 4 + 2] = drop.tint.blue
            tints[i * 4 + 3] = drop.tint.alpha
            merges[i] = drop.merge
        }
        val thickness = effects.refractionHeightDp / 24f
        glass.setIntUniform("count", count)
        glass.setFloatUniform("centers", centers)
        glass.setFloatUniform("halfSizes", halves)
        glass.setFloatUniform("cornerRadii", radii)
        glass.setFloatUniform("tints", tints)
        glass.setFloatUniform("mergeRadii", merges)
        glass.setFloatUniform("bevelWidth", (GlassEdge.Small.width * thickness * density).coerceAtLeast(1f))
        glass.setFloatUniform("extrusion", GlassEdge.Small.rise * thickness * density)
        glass.setFloatUniform("glow", effects.edgeLight)
        paint.shader = glass
        paint.alpha = (alpha * 255f).toInt().coerceIn(0, 255)
        // Past its own edges, for a piece that swells under a finger.
        val room = 10f * density
        canvas.drawRect(-room, -room, width + room, height + room, paint)
    }
}

/** Draws [drops] as pieces of clear glass. They are read as it is drawn, as in [meltingGlass]. */
internal fun Modifier.overlayGlass(
    drops: Density.(Size) -> List<GlassDrop>
): Modifier = drawBehind { drawGlass(drops(size)) }

internal fun DrawScope.drawGlass(pieces: List<GlassDrop>, alpha: Float = 1f) =
    GlassPen.draw(drawContext.canvas.nativeCanvas, size.width, size.height, density, pieces, alpha)

// ---- Motion -------------------------------------------------------------------------------------

/** A piece coming out of another, and going back in. */
internal fun travelSpring(out: Boolean): AnimationSpec<Float> =
    if (out) spring(0.78f, 80f, 0.001f) else spring(1f, 95f, 0.001f)

/** How large a piece is, [e] of the way out. */
internal fun travelScale(e: Float): Float = (e / 0.65f).coerceIn(0f, 1f)

/** How much of what is written on a piece shows, [e] of the way out. */
internal fun travelContent(e: Float): Float = ((e - 0.8f) / 0.2f).coerceIn(0f, 1f)

/** How far a piece reaches for the one it is leaving, in dp: most half way, and nothing at rest. */
internal fun travelMerge(e: Float): Float = 60f * GlassPrefs.now.melt * (4f * e * (1f - e)).coerceIn(0f, 1f)

private val PressedCorners = floatArrayOf(32f, 8f, 40f, 12f, 56f, 16f, 64f, 16f, 96f, 20f, 136f, 24f)

/** The corner a pressed piece squares off to, in dp, for how high it is. */
internal fun pressedCorner(height: Float): Float {
    val table = PressedCorners
    if (height <= table[0]) return table[1]
    for (i in 2 until table.size step 2) {
        if (height <= table[i]) {
            return lerp(table[i - 1], table[i + 1], (height - table[i - 2]) / (table[i] - table[i - 2]))
        }
    }
    return table.last()
}

/** Goes to [to], or straight there when Motion is off. */
internal suspend fun Animatable<Float, *>.go(to: Float, spec: AnimationSpec<Float>, still: Boolean) {
    if (still) snapTo(to) else animateTo(to, spec)
}

/**
 * A finger on a piece of glass: it swells ([grown]), a moment later takes the room of the pieces
 * next to it ([shove]), and its corners square off ([squish]). Even a quick tap swells it all the way.
 */
@Stable
internal class GlassPress(private val scope: CoroutineScope, private val still: () -> Boolean) {
    private val swell = Animatable(0f, 0.001f)
    private val push = Animatable(0f, 0.001f)
    private val corners = Animatable(0f, 0.001f)
    private var letGo: Job? = null

    val grown: Float get() = swell.value.coerceAtLeast(0f)
    val shove: Float get() = push.value
    val squish: Float get() = corners.value

    fun down() {
        letGo?.cancel()
        if (still()) return
        scope.launch { swell.animateTo(1f, spring(0.8f, 200f, 0.001f)) }
        scope.launch { push.animateTo(1f, spring(0.45f, 60f, 0.001f)) }
        scope.launch { corners.animateTo(1f, spring(0.6f, 800f, 0.001f)) }
    }

    fun up() {
        if (still()) return
        scope.launch { corners.animateTo(0f, spring(0.6f, 800f, 0.001f)) }
        letGo = scope.launch {
            snapshotFlow { swell.value }.first { it > 0.75f }
            launch { swell.animateTo(0f, spring(0.8f, 200f, 0.001f)) }
            push.animateTo(0f, spring(0.45f, 60f, 0.001f))
        }
    }

    companion object {
        /** How much of its own size a pressed piece gains. */
        val Growth: Float get() = GlassPrefs.now.pressGrowth
    }
}

/** Makes what it is on a button that [press] feels. */
@Composable
internal fun Modifier.glassButton(
    press: GlassPress,
    label: String,
    enabled: Boolean = true,
    role: Role = Role.Button,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit
): Modifier {
    val touches = remember { MutableInteractionSource() }
    val held = remember(press) { booleanArrayOf(false) }
    LaunchedEffect(touches, press) {
        touches.interactions.collect {
            when (it) {
                is PressInteraction.Press -> { held[0] = true; press.down() }
                is PressInteraction.Release, is PressInteraction.Cancel -> { held[0] = false; press.up() }
            }
        }
    }
    // Taken away with a finger still on it, it is let go of here: nothing above gets to hear of it.
    DisposableEffect(press) { onDispose { if (held[0]) press.up() } }
    return if (onLongClick == null) clickable(touches, indication = null, enabled = enabled, onClickLabel = label,
        role = role, onClick = onClick)
    else combinedClickable(touches, indication = null, enabled = enabled, onClickLabel = label,
        role = role, onLongClick = onLongClick, onClick = onClick)
}

/**
 * Makes what it is on a button that goes on for as long as it is held. [step] is called once for a
 * tap and over and over for a hold, and [done] when the finger is up, if it was called at all.
 */
@Composable
internal fun Modifier.glassRepeat(
    press: GlassPress,
    enabled: Boolean = true,
    step: () -> Unit,
    done: () -> Unit
): Modifier {
    val stepNow by rememberUpdatedState(step)
    val doneNow by rememberUpdatedState(done)
    val on = if (!enabled) Modifier else Modifier.pointerInput(press) {
        coroutineScope {
            awaitEachGesture {
                awaitFirstDown()
                press.down()
                var stepped = false
                val holding = launch {
                    delay(HoldMs)
                    var wait = 110L
                    while (true) {
                        stepped = true
                        stepNow()
                        delay(wait)
                        wait = (wait - 6L).coerceAtLeast(35L)
                    }
                }
                try {
                    val up = waitForUpOrCancellation()
                    if (up != null) {
                        up.consume()
                        if (!stepped) { stepped = true; stepNow() }
                    }
                } finally {
                    holding.cancel()
                    press.up()
                    if (stepped) doneNow()
                }
            }
        }
    }
    return this.then(on).semantics {
        role = Role.Button
        if (enabled) onClick { stepNow(); doneNow(); true } else disabled()
    }
}

private const val HoldMs = 350L
