/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package com.elitedarkkaiser.redmagic.ui.backgrounds

import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Particles background - small particles drift with velocity, friction and soft edge bounce.
 * Nearby particles connect with faint lines (same as constellation but more dynamic and dense).
 */
@Composable
fun ParticlesBackground(
    modifier: Modifier = Modifier,
    enableParallax: Boolean = true
) {
    val primaryColor   = MaterialTheme.colorScheme.primary
    val secondaryColor = MaterialTheme.colorScheme.secondary
    val tertiaryColor  = MaterialTheme.colorScheme.tertiary
    val context        = LocalContext.current

    val parallaxState = rememberParallaxState(
        enableParallax = enableParallax,
        sensitivity = 0.2f,
        context = context
    )

    // Particle state - mutable so physics loop can update positions each frame
    val particles = remember {
        mutableStateListOf<Particle>().apply {
            repeat(65) {

                // Create 3 particle size groups for more natural depth
                val radius = when (Random.nextFloat()) {
                    in 0f..0.6f -> 2.5f + Random.nextFloat() * 3f // small particles
                    in 0.6f..0.9f -> 4f + Random.nextFloat() * 4f // medium particles
                    else -> 7f + Random.nextFloat() * 5f // large particles
                }

                add(
                    Particle(
                        x = Random.nextFloat(),
                        y = Random.nextFloat(),
                        vx = (Random.nextFloat() - 0.5f) * 0.00018f,
                        vy = (Random.nextFloat() - 0.5f) * 0.00018f,
                        radius = radius,
                        colorIndex = it % 3
                    )
                )
            }
        }
    }

    // Physics loop - runs every display frame independently of Compose animation clock
    AnimationFrameEffect {
        var lastFrameMs = withInfiniteAnimationFrameMillis { it }
        // Physics integrates the time it skipped, so a slower step moves particles the same
        // distance in fewer, larger increments
        var elapsedMs = 0f
        var pendingDelta = 0f
        while (true) {
            withInfiniteAnimationFrameMillis { frameMs ->
                val delta = (frameMs - lastFrameMs).coerceIn(0L, 64L).toFloat()
                lastFrameMs = frameMs

                elapsedMs += delta
                pendingDelta += delta
                if (elapsedMs < BACKGROUND_STEP_INTERVAL_MS) return@withInfiniteAnimationFrameMillis
                elapsedMs -= BACKGROUND_STEP_INTERVAL_MS

                val speedScale = pendingDelta / 16.67f
                pendingDelta = 0f

                particles.forEachIndexed { index, p ->
                    var nx  = p.x  + p.vx * speedScale
                    var ny  = p.y  + p.vy * speedScale
                    var nvx = p.vx
                    var nvy = p.vy

                    // Soft edge bounce - reverse velocity and nudge back inside
                    if (nx < 0.02f) { nvx = abs(nvx); nx = 0.02f }
                    if (nx > 0.98f) { nvx = -abs(nvx); nx = 0.98f }
                    if (ny < 0.02f) { nvy = abs(nvy); ny = 0.02f }
                    if (ny > 0.98f) { nvy = -abs(nvy); ny = 0.98f }

                    // Tiny random drift to avoid completely straight paths
                    nvx += (Random.nextFloat() - 0.5f) * 0.000004f
                    nvy += (Random.nextFloat() - 0.5f) * 0.000004f

                    // Speed cap so particles never rocket across the screen
                    val speed = sqrt(nvx * nvx + nvy * nvy)
                    val maxSpeed = 0.00025f
                    if (speed > maxSpeed) {
                        nvx = nvx / speed * maxSpeed
                        nvy = nvy / speed * maxSpeed
                    }

                    particles[index] = p.copy(x = nx, y = ny, vx = nvx, vy = nvy)
                }
            }
        }
    }

    Canvas(modifier = modifier.fillMaxSize()) {
        val tiltX = parallaxState.tiltX.value
        val tiltY = parallaxState.tiltY.value

        val connectDist   = size.width * 0.22f
        val connectDistSq = connectDist * connectDist

        // Compute screen positions with parallax
        val positions = particles.map { p ->
            val parallaxStrength = 25f
            val baseX = p.x * size.width  + tiltX * parallaxStrength
            val baseY = p.y * size.height + tiltY * parallaxStrength
            Offset(baseX, baseY)
        }

        // Draw connection lines
        for (i in particles.indices) {
            for (j in i + 1 until particles.size) {
                val dx     = positions[i].x - positions[j].x
                val dy     = positions[i].y - positions[j].y
                val distSq = dx * dx + dy * dy
                if (distSq < connectDistSq) {
                    val proximity = 1f - sqrt(distSq) / connectDist
                    val alpha = proximity * proximity * 0.10f
                    val color = when ((particles[i].colorIndex + particles[j].colorIndex) % 3) {
                        0    -> primaryColor
                        1    -> secondaryColor
                        else -> tertiaryColor
                    }
                    drawLine(
                        color       = color.copy(alpha = alpha.coerceIn(0f, 0.18f)),
                        start       = positions[i],
                        end         = positions[j],
                        strokeWidth = 1.2f
                    )
                }
            }
        }

        // Draw particles
        particles.forEachIndexed { index, p ->
            val pos   = positions[index]
            val color = when (p.colorIndex) {
                0    -> primaryColor
                1    -> secondaryColor
                else -> tertiaryColor
            }
            val alpha  = 0.55f
            val radius = p.radius

            drawCircle(color = color.copy(alpha = alpha * 0.2f), radius = radius * 2f, center = pos)
            drawCircle(color = color.copy(alpha = alpha),        radius = radius,      center = pos)
        }
    }
}

private data class Particle(
    val x: Float,
    val y: Float,
    val vx: Float,
    val vy: Float,
    val radius: Float,
    val colorIndex: Int
)
