package com.elitedarkkaiser.redmagic.ui

import android.app.Activity
import android.content.Context
import android.text.format.DateFormat
import android.view.MotionEvent
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.TimePickerLayoutType
import androidx.compose.material3.TimePickerState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.drop
import java.util.Date
import java.util.TimeZone

/** Times of day as the phone writes them: 12 or 24 hour, in its own language. */
internal object ClockText {
    private val utc: TimeZone = TimeZone.getTimeZone("UTC")

    /**
     * [minutes] after midnight as a time. Worked out on a day in a zone with no clock changes, so
     * that 2:30 reads 2:30 on the one night a year the phone's own zone has no such time.
     */
    fun of(context: Context, minutes: Int): String =
        DateFormat.getTimeFormat(context).apply { timeZone = utc }.format(Date(minutes * 60_000L))

    /** A length of time: "45 min", "7 h", "7 h 30 min". */
    fun span(minutes: Int): String {
        val hours = minutes / 60
        val rest = minutes % 60
        return when {
            hours == 0 -> "$rest min"
            rest == 0 -> "$hours h"
            else -> "$hours h $rest min"
        }
    }
}

/**
 * The app's time picker: a clock face in the app's own colours, in the drawer the app's other
 * short tasks open in. It takes the place of the platform's dialog, which is drawn in the phone's
 * colours and not this app's and sits on the page like something from another app.
 *
 * The clock itself is Material 3's: hours and then minutes on one dial, dragged round or tapped,
 * with the time in figures above it that can be tapped to go back to either.
 */
internal object TimeSheet {

    /**
     * Opens the picker on [minutes] after midnight. [describe] is asked, at every change, for a
     * line saying what the time now on the clock would mean, and [onSet] is given the time that is
     * on it when Set is pressed. Closing the sheet any other way sets nothing.
     */
    @OptIn(ExperimentalMaterial3Api::class)
    fun show(
        activity: Activity,
        title: String,
        glyph: String,
        minutes: Int,
        describe: (Int) -> String,
        onSet: (Int) -> Unit
    ) {
        val m3 = M3(activity)
        val state = TimePickerState(
            initialHour = (minutes / 60).coerceIn(0, 23),
            initialMinute = (minutes % 60).coerceIn(0, 59),
            is24Hour = DateFormat.is24HourFormat(activity)
        )
        val clock = ComposeView(activity).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                MaterialTheme(colorScheme = m3.composeColorScheme()) {
                    // What the dial and the resting figures are set into. One step up the tonal
                    // ladder from the drawer, which is how Material draws a clock; or, where
                    // every card is tinted and that step is the drawer's own colour, one down.
                    val well = Color(if (CardStyle.tinted) m3.surfaceContainerLow else m3.surfaceContainerHighest)
                    val picked by remember { derivedStateOf { state.hour * 60 + state.minute } }
                    val view = LocalView.current
                    LaunchedEffect(state) {
                        // Felt at every step as it turns, the way a slider is, and heard at the
                        // twelve places round the dial that have a number: every hour, and
                        // every five minutes. A sound for each of sixty minutes is a rattle.
                        var last = state.hour * 60 + state.minute
                        snapshotFlow { state.hour * 60 + state.minute }.drop(1).collect { at ->
                            UiHaptics.perform(view, UiHaptics.Kind.TICK)
                            if (at / 5 != last / 5) UiSounds.play(activity, UiSounds.Sound.TICK)
                            last = at
                        }
                    }
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        TimePicker(
                            state = state,
                            colors = TimePickerDefaults.colors(
                                clockDialColor = well,
                                selectorColor = Color(m3.primary),
                                clockDialSelectedContentColor = Color(m3.onPrimary),
                                clockDialUnselectedContentColor = Color(m3.onSurface),
                                // The figure being set is in the accent, the same as the hand
                                // that sets it: one colour for "this is what you are moving".
                                timeSelectorSelectedContainerColor = Color(m3.primary),
                                timeSelectorSelectedContentColor = Color(m3.onPrimary),
                                timeSelectorUnselectedContainerColor = well,
                                timeSelectorUnselectedContentColor = Color(m3.onSurface),
                                periodSelectorBorderColor = Color(m3.outlineVariant),
                                periodSelectorSelectedContainerColor = Color(m3.secondaryContainer),
                                periodSelectorSelectedContentColor = Color(m3.onSecondaryContainer),
                                periodSelectorUnselectedContainerColor = Color.Transparent,
                                periodSelectorUnselectedContentColor = Color(m3.onSurfaceVariant)
                            ),
                            // Upright whichever way the phone is held: the drawer is a column.
                            layoutType = TimePickerLayoutType.Vertical
                        )
                        Text(
                            text = describe(picked),
                            color = Color(m3.onSurfaceVariant),
                            style = MaterialTheme.typography.bodyMedium,
                            textAlign = TextAlign.Center,
                            // Two lines kept whether or not both are used, so that the sheet
                            // does not change height under the finger as the wording changes.
                            minLines = 2,
                            maxLines = 2,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 16.dp)
                        )
                    }
                }
            }
        }

        lateinit var panel: Panel
        val content = M3Dialog.panel(activity).apply {
            addView(M3Dialog.header(activity, title, glyph = glyph))
            addView(
                HoldsItsDrags(activity).apply {
                    addView(clock, FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ))
                },
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = m3.dp(M3.Space.md) }
            )
            addView(M3Dialog.actionRow(
                activity, null,
                M3Dialog.textButton(activity, "Cancel") { panel.dismiss() },
                M3Dialog.filledButton(activity, "Set") {
                    onSet(state.hour * 60 + state.minute)
                    panel.dismiss()
                }
            ))
        }
        panel = M3Dialog.drawer(activity, content)
    }

    /**
     * Keeps a drag that starts on the clock on the clock. The drawer scrolls and can be pulled
     * shut, and both of those are decided by views above this one, which get to look at a drag
     * before what is inside them does. Round a dial half of every drag is up or down, and without
     * this the drawer would take those for its own.
     */
    private class HoldsItsDrags(context: Context) : FrameLayout(context) {
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            return super.dispatchTouchEvent(event)
        }
    }
}
