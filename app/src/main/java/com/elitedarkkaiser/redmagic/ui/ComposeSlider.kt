package com.elitedarkkaiser.redmagic.ui

import android.content.Context
import android.view.View
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.elitedarkkaiser.redmagic.ui.glassbar.rememberStill

/**
 * The real Material 3 [Slider] (androidx.compose.material3.Slider), hosted in a small ComposeView
 * so this app's hand-drawn tab screens can drop one in exactly where a hand-styled SeekBar used
 * to sit. With Liquid glass on it is the same slider with a glass thumb and track.
 */
class ComposeSlider(
    context: Context,
    initialValue: Float,
    initialValueRange: ClosedFloatingPointRange<Float>,
    initialSteps: Int = 0,
    private val onValueChange: (Float) -> Unit = {},
    private val onValueChangeFinished: (Float) -> Unit = {},
    private val onValueRendered: (Float) -> Unit = {}
) {
    private val valueState = mutableFloatStateOf(initialValue)
    private val rangeState = mutableStateOf(initialValueRange)
    private val stepsState = mutableStateOf(initialSteps)
    private val enabledState = mutableStateOf(true)

    var value: Float
        get() = valueState.floatValue
        set(newValue) {
            val range = rangeState.value
            valueState.floatValue = newValue.coerceIn(range.start, range.endInclusive)
        }

    /** Mutable so a slider whose range depends on live-read hardware state (e.g. display density,
     *  spanning a spread either side of the panel's own value) can widen or narrow it later. */
    var valueRange: ClosedFloatingPointRange<Float>
        get() = rangeState.value
        set(newRange) { rangeState.value = newRange }

    var isEnabled: Boolean
        get() = enabledState.value
        set(newValue) { enabledState.value = newValue }

    private val ticker = UiSounds.SliderTicker(context) { view }

    val view: View = ComposeView(context).apply {
        setContent {
            val m3 = M3(context)
            val range = rangeState.value
            val current = valueState.floatValue.coerceIn(range.start, range.endInclusive)
            val scheme = m3.composeColorScheme()
            LaunchedEffect(current) { onValueRendered(current) }
            val change: (Float) -> Unit = { newValue ->
                valueState.floatValue = newValue
                ticker.onValue(newValue, rangeState.value, stepsState.value)
                onValueChange(newValue)
            }
            val finished = {
                ticker.reset()
                onValueChangeFinished(valueState.floatValue)
            }
            MaterialTheme(colorScheme = scheme) {
                if (GlassPrefs.on) GlassTrackSlider(m3, current, range, change, finished)
                else Slider(
                    value = current,
                    onValueChange = change,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = enabledState.value,
                    valueRange = range,
                    steps = stepsState.value,
                    onValueChangeFinished = finished,
                    colors = SliderDefaults.colors().copy(
                        thumbColor = Color(m3.primary),
                        activeTrackColor = Color(m3.primary),
                        activeTickColor = Color(m3.onPrimary),
                        inactiveTrackColor = Color(m3.secondaryContainer),
                        inactiveTickColor = Color(m3.onSecondaryContainer)
                    )
                )
            }
        }
    }

    /** The same slider, feeling and all, drawn as glass: see [drawGlassSlider]. */
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun GlassTrackSlider(
        m3: M3, current: Float, range: ClosedFloatingPointRange<Float>,
        change: (Float) -> Unit, finished: () -> Unit
    ) {
        val touches = remember { MutableInteractionSource() }
        val pressed by touches.collectIsPressedAsState()
        val dragged by touches.collectIsDraggedAsState()
        val held by animateFloatAsState(if (pressed || dragged) 1f else 0f,
            if (rememberStill()()) snap() else spring(0.55f, 420f), label = "held")
        val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        val steps = stepsState.value
        val stops = remember(steps) { if (steps > 0) List(steps + 2) { it / (steps + 1f) } else emptyList() }
        val on = enabledState.value
        Slider(
            value = current,
            onValueChange = change,
            modifier = Modifier.fillMaxWidth(),
            enabled = on,
            onValueChangeFinished = finished,
            interactionSource = touches,
            steps = steps,
            // Only the room for it: the drop is drawn with the track, over all of the slider.
            thumb = { Spacer(Modifier.size(GlassThumbWidth, 44.dp)) },
            track = {
                val fraction = (current - range.start) / (range.endInclusive - range.start).coerceAtLeast(1e-6f)
                Canvas(Modifier.fillMaxWidth().height(44.dp)) {
                    val out = GlassThumbWidth.toPx() / 2f
                    inset(-out, 0f) {
                        drawGlassSlider(fraction.coerceIn(0f, 1f), held, stops, rtl,
                            accent = Color(if (on) m3.primary else m3.onSurface),
                            quiet = Color(m3.secondaryContainer),
                            stop = Color(m3.onSecondaryContainer), stopFilled = Color(m3.onPrimary),
                            alpha = if (on) 1f else M3.Metrics.disabledAlpha)
                    }
                }
            },
            valueRange = range
        )
    }
}
