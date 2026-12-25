package com.elitedarkkaiser.redmagic.ui

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.text.Editable
import android.text.InputFilter
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.elitedarkkaiser.redmagic.LedColor
import com.elitedarkkaiser.redmagic.storage.AppPrefs

/** The row under a light's colours that lights it in any other. */
internal class LedCustomColorUi(
    private val activity: Activity,
    private val current: () -> Int,
    private val onPicked: (Int) -> Unit
) {
    private val m3 = M3(activity)
    private val swatch = CycleSwatch(activity).apply {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** The colour on the row, which is the one the picker opens on. */
    private var drawn = 0xFFFFFF

    val view: View = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = m3.dp(56)
        isClickable = true
        isFocusable = true
        addView(swatch)
        addView(M3Dialog.hGap(activity, 12))
        addView(TextView(activity).apply {
            text = "Custom colour"
            m3.styleText(this, M3.Type.bodyLarge, m3.onSurface)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        setOnClickListener { if (isEnabled) pick() }
        m3.springPress(this)
    }

    /** Shows what is picked now, and whether there is a lit light to pick for. */
    fun refresh(enabled: Boolean = true) {
        val picked = LedColor.isCustom(current())
        drawn = shown()
        swatch.setSwatch(listOf(ColorPaletteDialog.hex(drawn)), picked)
        view.isSelected = picked
        view.isEnabled = enabled
        view.alpha = if (enabled) 1f else M3.Metrics.disabledAlpha
        view.contentDescription = "Custom colour" + if (picked) ", selected" else ""
    }

    /** The light's own custom colour, or the last one picked for any light. */
    private fun shown(): Int = current().takeIf(LedColor::isCustom)?.let(LedColor::rgb)
        ?: prefs().getInt(LAST, 0xFFFFFF)

    private fun prefs() = activity.getSharedPreferences(AppPrefs.PREFS_NAME, Context.MODE_PRIVATE)

    private fun pick() {
        var id = LedColor.custom(drawn)
        var syncing = false
        val wheel = ColorWheelView(activity)
        val field = M3Dialog.textField(activity, "#RRGGBB").apply {
            filters = arrayOf(InputFilter.LengthFilter(7))
        }

        fun show(rgb: Int, from: View?) {
            // At its brightest, as it will be lit: the light has a brightness of its own.
            id = LedColor.custom(rgb)
            val full = LedColor.rgb(id) ?: return
            syncing = true
            if (from !== wheel) wheel.setColor(Color.BLACK or full)
            if (from !== field) field.setText(ColorPaletteDialog.hex(full))
            syncing = false
        }

        wheel.onColorChanged = { show(it, wheel) }
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (syncing) return
                val digits = s?.toString()?.trim()?.removePrefix("#")?.takeIf { it.length == 6 } ?: return
                digits.toIntOrNull(16)?.let { show(it, field) }
            }
        })

        lateinit var panel: Panel
        val content = M3Dialog.panel(activity).apply {
            // Takes the focus, so that the keyboard stays down until the field is tapped.
            isFocusableInTouchMode = true
            addView(M3Dialog.title(activity, "Custom colour"))
            addView(wheel, LinearLayout.LayoutParams(m3.dp(232), m3.dp(232)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = m3.dp(8)
                bottomMargin = m3.dp(12)
            })
            addView(field)
            addView(M3Dialog.actionRow(
                activity,
                leading = M3Dialog.tonalButton(activity, "Cancel") { panel.dismiss() },
                M3Dialog.filledButton(activity, "Use") {
                    panel.dismiss()
                    LedColor.rgb(id)?.let { prefs().edit().putInt(LAST, it).apply() }
                    onPicked(id)
                }
            ))
        }
        show(drawn, null)
        panel = M3Dialog.drawer(activity, content)
        content.requestFocus()
    }

    private companion object {
        const val LAST = "led_custom_color"
    }
}
