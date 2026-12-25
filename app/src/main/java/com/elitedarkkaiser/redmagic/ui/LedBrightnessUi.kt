package com.elitedarkkaiser.redmagic.ui

import android.app.Activity
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.elitedarkkaiser.redmagic.LedBrightness
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/** The brightness slider on each light's own page. */
internal object LedBrightnessUi {
    /** One thread, so that levels reach the light in the order they were picked. */
    private val writes = Executors.newSingleThreadExecutor()

    /** In fives, so that a level can be gone back to. */
    fun rounded(raw: Float): Int = (raw / 5f).roundToInt() * 5

    /** The pill that shows a slider's value. */
    fun valueChip(activity: Activity, m3: M3): TextView = TextView(activity).apply {
        m3.styleText(this, M3.Type.labelLarge, m3.onSecondaryContainer)
        gravity = Gravity.CENTER
        includeFontPadding = false
        background = m3.surfaceShape(m3.secondaryContainer, M3.Shape.full)
        minWidth = m3.dp(52)
        setPadding(m3.dp(12), m3.dp(4), m3.dp(12), m3.dp(4))
    }

    fun block(activity: Activity, zone: LedBrightness.Zone): LinearLayout {
        val m3 = M3(activity)
        val chip = valueChip(activity, m3)
        fun show(raw: Float) { chip.text = "${rounded(raw)}%" }
        val start = LedBrightness.level(zone).toFloat()
        show(start)

        val context = activity.applicationContext
        val waiting = AtomicBoolean()
        val slider = ComposeSlider(
            context = activity,
            initialValue = start,
            initialValueRange = LedBrightness.MIN.toFloat()..LedBrightness.FULL.toFloat(),
            onValueChange = { raw ->
                show(raw)
                if (rounded(raw) != LedBrightness.level(zone)) {
                    LedBrightness.set(activity, zone, rounded(raw))
                    // A steady light follows the finger, one write at a time and always the newest
                    // level. A moving one would start over at every step, so it waits for the end.
                    if (LedBrightness.effect(context, zone) == "steady" && waiting.compareAndSet(false, true)) writes.execute {
                        waiting.set(false)
                        LedBrightness.reapply(context, zone)
                    }
                }
            },
            onValueChangeFinished = { raw ->
                LedBrightness.set(activity, zone, rounded(raw))
                writes.execute {
                    if (!LedBrightness.reapply(context, zone)) UiToast.error(context, "Couldn't dim this light")
                }
            },
            onValueRendered = { show(it) }
        )

        return m3.insetGroup().apply {
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(TextView(activity).apply {
                    text = "Brightness"
                    m3.styleText(this, M3.Type.titleSmall, m3.onSurfaceVariant)
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(chip)
            })
            addView(slider.view, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
    }
}
