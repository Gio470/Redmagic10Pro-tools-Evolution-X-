package com.elitedarkkaiser.redmagic.ui

import android.app.Activity
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView
import com.elitedarkkaiser.redmagic.ui.glassbar.GlassSample
import com.google.android.material.materialswitch.MaterialSwitch
import kotlin.math.roundToInt

/** Every setting of the app's glass, over a picture of it. Saved as they are moved, and in use at once. */
object GlassPlaygroundUi {
    private enum class Part(val label: String) { GLASS("Glass"), BAR("Bar"), BUTTONS("Buttons"), MENU("Menu") }

    fun block(activity: Activity, m3: M3): LinearLayout {
        val syncs = mutableListOf<() -> Unit>()
        fun update(next: GlassPrefs.Effects) = GlassPrefs.setEffects(activity, next)

        fun LinearLayout.slider(name: String, max: Float, read: (GlassPrefs.Effects) -> Float,
            format: (Float) -> String, write: (GlassPrefs.Effects, Float) -> GlassPrefs.Effects) {
            val value = TextView(activity).apply {
                m3.styleText(this, M3.Type.labelLarge, m3.primary)
                text = format(read(GlassPrefs.now))
            }
            addView(LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, m3.dp(M3.Space.sm), 0, 0)
                addView(TextView(activity).apply {
                    text = name
                    m3.styleText(this, M3.Type.bodyLarge, m3.onSurface)
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(value)
            })
            val control = ComposeSlider(
                activity,
                initialValue = read(GlassPrefs.now) / max,
                initialValueRange = 0f..1f,
                initialSteps = 0,
                onValueChange = { fraction ->
                    update(write(GlassPrefs.now, fraction * max))
                    value.text = format(read(GlassPrefs.now))
                }
            )
            syncs += {
                control.value = read(GlassPrefs.now) / max
                value.text = format(read(GlassPrefs.now))
            }
            addView(control.view, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        fun LinearLayout.toggle(name: String, read: (GlassPrefs.Effects) -> Boolean, detail: String? = null,
            write: (GlassPrefs.Effects, Boolean) -> GlassPrefs.Effects) {
            val switch = MaterialSwitch(activity).apply {
                isChecked = read(GlassPrefs.now)
                setOnCheckedChangeListener { _, on -> if (on != read(GlassPrefs.now)) update(write(GlassPrefs.now, on)) }
            }
            syncs += { switch.isChecked = read(GlassPrefs.now) }
            addView(LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, m3.dp(M3.Space.sm), 0, 0)
                addView(LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(TextView(activity).apply {
                        text = name
                        m3.styleText(this, M3.Type.bodyLarge, m3.onSurface)
                    })
                    if (detail != null) addView(caption(activity, m3, detail))
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = m3.dp(M3.Space.md)
                })
                addView(switch)
                setOnClickListener { switch.toggle() }
            })
        }

        fun dp(v: Float) = "${v.roundToInt()} dp"
        fun percent(v: Float) = "${(v * 100).roundToInt()}%"

        val parts = Part.entries.associateWith { part ->
            LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                when (part) {
                    Part.GLASS -> {
                        slider("Blur", GlassPrefs.MAX_BLUR_DP, { it.blurRadiusDp }, ::dp) { e, v -> e.copy(blurRadiusDp = v) }
                        slider("Thickness", GlassPrefs.MAX_REFRACTION_HEIGHT_DP, { it.refractionHeightDp }, ::dp) { e, v ->
                            e.copy(refractionHeightDp = v)
                        }
                        slider("Bend", GlassPrefs.MAX_REFRACTION_AMOUNT_DP, { it.refractionAmountDp }, ::dp) { e, v ->
                            e.copy(refractionAmountDp = v)
                        }
                        toggle("Dynamic tint", { it.themedTint }, "Colors the glass from your theme.") { e, v ->
                            e.copy(themedTint = v)
                        }
                        toggle("Dispersion", { it.dispersion }, "Rainbow edges, like a lens.") { e, v ->
                            e.copy(dispersion = v)
                        }
                    }
                    Part.BAR -> {
                        addView(caption(activity, m3, "See these on the bar below."))
                        slider("Tint", GlassPrefs.MAX_TINT, { it.tintAlpha }, ::percent) { e, v -> e.copy(tintAlpha = v) }
                        slider("Docked bar corner", GlassPrefs.MAX_DOCKED_CORNER_DP, { it.dockedCornerDp }, ::dp) { e, v ->
                            e.copy(dockedCornerDp = v)
                        }
                        toggle("Depth effect", { it.depthEffect }) { e, v -> e.copy(depthEffect = v) }
                    }
                    Part.BUTTONS -> {
                        slider("Tint", 1f, { it.buttonTint }, ::percent) { e, v -> e.copy(buttonTint = v) }
                        slider("Edge light", GlassPrefs.MAX_EDGE_LIGHT, { it.edgeLight }, ::percent) { e, v ->
                            e.copy(edgeLight = v)
                        }
                        slider("Melting", GlassPrefs.MAX_MELT, { it.melt }, ::percent) { e, v -> e.copy(melt = v) }
                        slider("Press size", GlassPrefs.MAX_PRESS_GROWTH, { it.pressGrowth }, ::percent) { e, v ->
                            e.copy(pressGrowth = v)
                        }
                    }
                    Part.MENU -> {
                        slider("Blur", GlassPrefs.MAX_MENU_BLUR_DP, { it.menuBlurDp }, ::dp) { e, v ->
                            e.copy(menuBlurDp = v)
                        }
                        slider("Tint", 1f, { it.menuTint }, ::percent) { e, v -> e.copy(menuTint = v) }
                        slider("L and R tint", 1f, { it.markerTint }, ::percent) { e, v -> e.copy(markerTint = v) }
                    }
                }
            }
        }

        val shown = mutableStateOf(Part.GLASS)
        val sample = ComposeView(activity).apply {
            setContent { GlassSample(M3(activity), menu = shown.value == Part.MENU) }
        }
        fun show(part: Part) {
            shown.value = part
            parts.forEach { (each, view) -> view.visibility = if (each == part) View.VISIBLE else View.GONE }
            // The bar itself is on screen, and is its own picture.
            sample.visibility = if (part == Part.BAR) View.GONE else View.VISIBLE
        }

        return m3.block("Glass playground", Icons.GLASS).apply {
            val hint = caption(activity, m3, "")
            fun say() {
                hint.text = if (GlassPrefs.on) "Changes show right away." else "Turn on Liquid glass to use these."
            }
            say()
            GlassPrefs.follow(hint) { say() }
            addView(hint)
            val gap = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = m3.dp(M3.Space.sm) }
            addView(ChoiceGroup(activity, Part.entries.map { Choice(it.label, it) }, Part.GLASS,
                ChoiceGroup.Style.LIQUID) { show(it) }.view, gap)
            addView(sample, LinearLayout.LayoutParams(gap))
            parts.values.forEach { addView(it, LinearLayout.LayoutParams(gap)) }
            show(Part.GLASS)

            addView(LinearLayout(activity).apply {
                gravity = Gravity.END
                setPadding(0, m3.dp(M3.Space.sm), 0, 0)
                addView(M3Dialog.textButton(activity, "Reset all") {
                    update(GlassPrefs.DEFAULT)
                    syncs.forEach { it() }
                })
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
    }

    private fun caption(activity: Activity, m3: M3, text: String): TextView = TextView(activity).apply {
        this.text = text
        m3.styleText(this, M3.Type.bodySmall, m3.onSurfaceVariant)
    }
}
