/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package com.elitedarkkaiser.redmagic.ui.backgrounds

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.animation.core.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Offset
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

// Tilt shifts the artwork by about a dozen pixels at full range, so smaller steps land under a pixel
private const val TILT_TARGET_THRESHOLD = 0.02f

// Backgrounds drift slowly enough that a 60 Hz step is indistinguishable from a 120 Hz one,
// and every skipped step is a full-screen repaint the GPU does not have to make.
// The cadence stays the same behind sheets and dialogs, where the backdrop is still on screen
internal const val BACKGROUND_STEP_INTERVAL_MS = 16f

/**
 * Runs [frameLoop] for as long as the host stays resumed, cancelling the moment it stops. A
 * background left ticking behind the lock screen or another activity keeps the frame clock awake
 * and repaints the canvas for nobody. This app's own dialogs (M3Dialog) are plain Dialogs over the
 * same window rather than full-screen Compose content, so there is no "covered" state to gate on
 * beyond the lifecycle itself.
 * Named with uppercase as required by Compose convention for Unit-returning Composables.
 */
@Composable
fun AnimationFrameEffect(frameLoop: suspend CoroutineScope.() -> Unit) {
    val lifecycleOwner = LocalLifecycleOwner.current

    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            frameLoop()
        }
    }
}

/**
 * Time in ms since the background was first shown, counted only while the app is in front.
 * The value only steps once per [BACKGROUND_STEP_INTERVAL_MS], so a high refresh rate display
 * does not repaint the backdrop more often than its slow drift can show.
 */
@Composable
fun rememberAnimatedTime(): State<Float> {
    val time = remember { mutableFloatStateOf(0f) }

    AnimationFrameEffect {
        var lastFrameMs = withInfiniteAnimationFrameMillis { it }
        // elapsedMs says when a step is due, pendingTime is how far that step goes
        var elapsedMs = 0f
        var pendingTime = 0f
        while (true) {
            withInfiniteAnimationFrameMillis { frameMs ->
                val delta = (frameMs - lastFrameMs).coerceIn(0L, 64L).toFloat()
                lastFrameMs = frameMs

                elapsedMs += delta
                pendingTime += delta
                if (elapsedMs >= BACKGROUND_STEP_INTERVAL_MS) {
                    time.floatValue += pendingTime
                    // Carry the remainder so the step keeps its cadence on 90 Hz panels too
                    elapsedMs -= BACKGROUND_STEP_INTERVAL_MS
                    pendingTime = 0f
                }
            }
        }
    }
    return time
}

/**
 * Parallax sensor state holder
 */
data class ParallaxState(
    val tiltX: State<Float>,
    val tiltY: State<Float>
)

/**
 * Reusable parallax effect using device accelerometer
 * Returns ParallaxState with current tilt values as State objects
 *
 * @param enableParallax Whether parallax effect is enabled
 * @param sensitivity Multiplier for tilt sensitivity
 */
@Composable
fun rememberParallaxState(
    enableParallax: Boolean,
    sensitivity: Float,
    context: Context
): ParallaxState {
    val smoothTiltX = remember { Animatable(0f) }
    val smoothTiltY = remember { Animatable(0f) }
    val tiltTarget = remember { MutableStateFlow(Offset.Zero) }

    // A single pair of springs chases the latest target. Starting a fresh pair per sensor event
    // meant a hundred coroutines a second, each cancelling the spring the one before had just begun
    LaunchedEffect(enableParallax) {
        if (!enableParallax) {
            tiltTarget.value = Offset.Zero
            smoothTiltX.snapTo(0f)
            smoothTiltY.snapTo(0f)
            return@LaunchedEffect
        }

        tiltTarget.collectLatest { target ->
            coroutineScope {
                launch {
                    smoothTiltX.animateTo(
                        targetValue = target.x,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioMediumBouncy,
                            stiffness = Spring.StiffnessLow
                        )
                    )
                }
                launch {
                    smoothTiltY.animateTo(
                        targetValue = target.y,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioMediumBouncy,
                            stiffness = Spring.StiffnessLow
                        )
                    )
                }
            }
        }
    }

    val owner = LocalLifecycleOwner.current
    LaunchedEffect(enableParallax, owner) {
        if (!enableParallax) return@LaunchedEffect

        val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            ?: return@LaunchedEffect

        // Only while the app is in front: left on, the sensor goes on reporting under a game.
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            // Calibration belongs to one registration, so the baseline resets with the listener itself
            var baselineX = 0f
            var baselineY = 0f
            var isCalibrated = false

            val listener = object : SensorEventListener {
                override fun onSensorChanged(event: SensorEvent) {
                    if (!isCalibrated) {
                        baselineX = event.values[0]
                        baselineY = event.values[1]
                        isCalibrated = true
                    }

                    val rawTiltX = event.values[0] - baselineX
                    val rawTiltY = -(event.values[1] - baselineY)
                    val target = Offset(rawTiltX * sensitivity, rawTiltY * sensitivity)

                    // Sensor noise alone would retarget the springs forever, keeping the frame clock
                    // awake even with the device flat on a table
                    if ((target - tiltTarget.value).getDistance() > TILT_TARGET_THRESHOLD) {
                        tiltTarget.value = target
                    }
                }

                override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
            }

            // The spring does the smoothing, so a faster stream only produces targets it never reaches
            sensorManager.registerListener(
                listener,
                accelerometer,
                SensorManager.SENSOR_DELAY_UI
            )

            try { awaitCancellation() } finally { sensorManager.unregisterListener(listener) }
        }
    }

    // Read without being watched. The springs move on every frame of the panel; a background picks
    // up the newest tilt on its own next step, and is not repainted in between for it.
    return remember {
        fun quiet(of: Animatable<Float, AnimationVector1D>) = object : State<Float> {
            override val value: Float get() = Snapshot.withoutReadObservation { of.value }
        }
        ParallaxState(tiltX = quiet(smoothTiltX), tiltY = quiet(smoothTiltY))
    }
}
