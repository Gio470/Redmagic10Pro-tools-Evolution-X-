package com.elitedarkkaiser.redmagic.ui

import android.widget.CompoundButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.elitedarkkaiser.redmagic.HardwareController
import com.elitedarkkaiser.redmagic.ui.phone3d.PhoneHero
import com.elitedarkkaiser.redmagic.ui.phone3d.PhoneScene
import com.google.android.material.materialswitch.MaterialSwitch

object CoolingTabUi {
    /** How long after a press the level is written, so a run of them writes once and not each time. */
    private const val STEP_WRITE_DEBOUNCE_MS = 180L

    /** How long after the user last changed the level a status pass may change what is shown. */
    private const val FAN_TOUCH_SETTLE_MS = 1_500L

    private const val MAX_LEVEL = 5

    /** The page's writes to the fan, one after another, so that the last one asked for is the last made. */
    private val fanWrites = java.util.concurrent.Executors.newSingleThreadExecutor()

    data class Refs(
        val curveStatusText: TextView,
        /** The level the fan is set to, 0 to 5, from state. Shown on the page's glass button. */
        val fanLevel: () -> Int,
        val fanPowerSwitch: CompoundButton,
        /**
         * Move the switches to match state read back from the device, WITHOUT re-running what a
         * tap on them does.
         *
         * Assigning isChecked fires the change listener exactly as a tap does, and these listeners
         * write the hardware and then ask for a status refresh -- so a plain assignment from inside
         * a refresh feeds straight back into another one.
         */
        val setFanPowerChecked: (Boolean) -> Unit,
        val setAutoCurveChecked: (Boolean) -> Unit,
        /**
         * Take the level from what the fan is actually running at. It starts at 0 and is
         * otherwise only changed by a press or a curve, so with the fan already at level 3 the app
         * would open showing the opposite of what the hardware was doing.
         */
        val syncFanLevel: (Int) -> Unit,
        /** One fan level up or down. */
        val stepFanLevel: (Int) -> Unit,
        /** Restyles the Quiet/Balanced/Turbo chips to show which curve is active. */
        val refreshCurveSelection: (String) -> Unit,
        /** Dims and disables the curve chips while auto mode owns the fan curve. */
        val setCurveControlsEnabled: (Boolean) -> Unit,
        /** Has the curve chips follow the fan being on or off, without touching its switch. */
        val applyFanEnabledState: (Boolean) -> Unit
    )

    fun create(deps: CoolingTabDeps): Refs {
        val container = deps.scrollTabContainer()
        val context = container.context
        val m3 = M3(context)

        lateinit var curveStatusText: TextView
        lateinit var autoCurveCheck: MaterialSwitch
        lateinit var fanPowerSwitch: MaterialSwitch

        // The level as the page shows it: where the user has just put it, or what was last read.
        var shownLevel by mutableIntStateOf(0)

        // True from a press until the level has been written, so a status pass landing in between
        // doesn't put the old one back.
        var settingFanLevel = false
        // When the user last changed it. A status pass that had already read the hardware before
        // that is still carrying the old level, and lands after the flag above is false again.
        var lastFanTouchAt = 0L

        // Set while a switch is being moved to match the device rather than by a tap. Without it
        // the listener treats the app's own correction as a fresh instruction and writes it back.
        var settingSwitches = false

        // Fan level writes, debounced onto one worker.
        val fanWriteHandler = android.os.Handler(context.mainLooper)
        var pendingFanWrite: Runnable? = null

        /** A level still waiting to be written would undo whatever is chosen after it. */
        fun cancelPendingFanWrite() {
            pendingFanWrite?.let { fanWriteHandler.removeCallbacks(it) }
            pendingFanWrite = null
            settingFanLevel = false
        }

        fun writeFanLevel(level: Int) {
            pendingFanWrite?.let { fanWriteHandler.removeCallbacks(it) }
            val write = Runnable {
                pendingFanWrite = null
                fanWrites.execute {
                    // Switched off or handed to automatic control since.
                    val wanted = deps.getFanPowerEnabled() && !deps.getAutoFanCurveEnabled()
                    if (wanted && !HardwareController.setFanLevel(level)) {
                        UiToast.error(context, "Couldn't set the fan speed. Check root access.")
                    }
                    // After the write, never beside it: a status pass that overtakes it reads the
                    // old level and puts that back. The flag stays set across the whole round trip
                    // for the same reason.
                    deps.fanChanged()
                    fanWriteHandler.post {
                        lastFanTouchAt = android.os.SystemClock.uptimeMillis()
                        // Unless another press has come since, and is still to be written.
                        if (pendingFanWrite == null) settingFanLevel = false
                    }
                }
            }
            pendingFanWrite = write
            fanWriteHandler.postDelayed(write, STEP_WRITE_DEBOUNCE_MS)
        }

        // ---- Fan curve buttons: one connected button group, Material 3 Expressive's
        // single-select group, in place of the three separate chips this row used to build. The
        // group owns the selection itself, so the old restyle-every-chip-after-a-tap step is gone
        // -- refreshCurveSelection just tells it which curve is current.
        val curves = listOf("Quiet" to "quiet", "Balanced" to "balanced", "Turbo" to "turbo")
        val curveIcons = mapOf("quiet" to Icons.QUIET, "balanced" to Icons.BALANCED, "turbo" to Icons.TURBO)
        lateinit var curveGroup: ChoiceGroup<String>

        fun refreshCurveSelection(selected: String) {
            curveGroup.value = selected
        }

        fun selectCurve(curve: String, label: String) {
            if (deps.getAutoFanCurveEnabled()) return
            cancelPendingFanWrite()
            deps.setSelectedCurve(curve)
            deps.setSelectedCurveSaved(curve)
            curveStatusText.text = curveStatusFor(curve, false)
            refreshCurveSelection(curve)
            // applyFanCurve reads the temperature and writes the level, both root shells. On the
            // calling (main) thread that blocked the tap; and the refresh has to follow the write
            // rather than race it, same as the fan switch.
            fanWrites.execute {
                // Switched off or handed to automatic control since.
                if (!deps.getFanPowerEnabled() || deps.getAutoFanCurveEnabled()) return@execute
                val level = HardwareController.applyFanCurve(curve)
                if (level != null) com.elitedarkkaiser.redmagic.saveLastFanLevelStorage(context, level)
                // Turned on while that was under way: it is to set its own level over this one.
                if (deps.getAutoFanCurveEnabled()) deps.startAutoFanService()
                // applyFanCurve gives up before writing anything when it cannot read the
                // temperature.
                if (level == null) {
                    UiToast.error(context, "Couldn't read the temperature to apply $label")
                }
                context.mainLooper.let { looper ->
                    android.os.Handler(looper).post {
                        if (level != null) shownLevel = level.coerceIn(0, MAX_LEVEL)
                    }
                }
                deps.fanChanged()
            }
        }

        curveGroup = ChoiceGroup(context, curves.map { Choice(it.first, it.second, curveIcons[it.second]) },
            deps.getSelectedCurve()) { curve ->
            selectCurve(curve, curves.first { it.second == curve }.first)
        }

        // Remembered so a repeat is a no-op: assigning isEnabled is a Compose
        // recomposition, and the status refresh calls this on every pass.
        var curveControlsEnabled: Boolean? = null

        fun setCurveControlsEnabled(enabled: Boolean) {
            if (curveControlsEnabled == enabled) return
            curveControlsEnabled = enabled
            // An M3 Compose component, which draws its own disabled state (content at 38%) once
            // told it is disabled -- dimming the view as well would leave it barely there.
            curveGroup.isEnabled = enabled
        }

        // Master gate for what the fan-power switch governs: the curve chips, which do nothing
        // with the fan off. Auto mode is stood down when the fan is switched off -- otherwise its
        // background service would keep re-enabling the fan on its own temperature-driven
        // schedule, silently undoing the switch.
        fun applyFanEnabledState(fanOn: Boolean) =
            setCurveControlsEnabled(fanOn && !deps.getAutoFanCurveEnabled())

        val modeRow = curveGroup.view

        curveStatusText = TextView(context).apply {
            text = curveStatusFor(deps.getSelectedCurve(), deps.getAutoFanCurveEnabled())
            m3.styleText(this, M3.Type.bodyMedium, m3.onSurfaceVariant)
            setPadding(0, m3.dp(M3.Space.xxs), 0, m3.dp(M3.Space.md))
        }

        autoCurveCheck = MaterialSwitch(context).apply {
            isChecked = deps.getAutoFanCurveEnabled()
            setOnCheckedChangeListener { _, checked ->
                if (settingSwitches) return@setOnCheckedChangeListener
                cancelPendingFanWrite()
                if (checked && !deps.getFanPowerEnabled()) {
                    // It runs the fan, so the fan is on: shown off, the page would say one thing
                    // and the fan do another.
                    com.elitedarkkaiser.redmagic.FreshInstallDefaults.keepUserChoice(context, "fan")
                    deps.setFanPowerEnabled(true)
                    deps.saveFanPowerEnabled(true)
                    settingSwitches = true
                    fanPowerSwitch.isChecked = true
                    settingSwitches = false
                }
                deps.setAutoFanCurveEnabled(checked)
                deps.setAutoFanEnabledSaved(checked)
                deps.updateManualCurveUiState()

                if (checked) {
                    deps.startAutoFanService()
                } else {
                    deps.stopAutoFanService()
                }
                curveStatusText.text = curveStatusFor(deps.getSelectedCurve(), checked)
                applyFanEnabledState(deps.getFanPowerEnabled())
                if (!checked && deps.getFanPowerEnabled()) {
                    // It may have left the fan standing still, and by hand On means running.
                    fanWrites.execute {
                        val (on, level) = com.elitedarkkaiser.redmagic.parts.CoolingOverrides.readChosen()
                        if ((!on || level == 0) && deps.getFanPowerEnabled() && !deps.getAutoFanCurveEnabled()) {
                            HardwareController.setFanLevel(com.elitedarkkaiser.redmagic.lastFanLevelStorage(context))
                        }
                        deps.fanChanged()
                    }
                } else {
                    deps.refreshStatus()
                }
            }
        }

        // ---- Fan power: the master switch over everything on this tab that only means anything
        // while the fan runs -- its level and the whole fan curve.
        fanPowerSwitch = MaterialSwitch(context).apply {
            isChecked = deps.getFanPowerEnabled()
            setOnCheckedChangeListener { _, checked ->
                if (settingSwitches) return@setOnCheckedChangeListener
                cancelPendingFanWrite()
                com.elitedarkkaiser.redmagic.FreshInstallDefaults.keepUserChoice(context, "fan")
                deps.setFanPowerEnabled(checked)
                deps.saveFanPowerEnabled(checked)
                if (!checked && autoCurveCheck.isChecked) {
                    // Toggling this fires autoCurveCheck's own listener, which is the one place
                    // that already knows how to turn auto mode off correctly (persist it, stop
                    // the service, update the status text).
                    autoCurveCheck.isChecked = false
                }
                applyFanEnabledState(checked)
                val automatic = autoCurveCheck.isChecked
                // With a level of its own: switched on alone, the fan stands still where the last
                // level written was 0, with the switch saying On.
                val level = if (!checked || automatic) 0
                    else com.elitedarkkaiser.redmagic.lastFanLevelStorage(context)
                if (level > 0) shownLevel = level
                lastFanTouchAt = android.os.SystemClock.uptimeMillis()
                // A root shell call blocks, and this is a
                // tap on the switch itself -- left synchronous, the switch's own toggle animation
                // stalled until the round trip landed.
                fanWrites.execute {
                    val done = if (level > 0) HardwareController.setFanLevel(level) else HardwareController.enableFan(checked)
                    if (!done) {
                        UiToast.error(context,
                            "Couldn't turn the fan ${if (checked) "on" else "off"}. Check root access.")
                    }
                    if (checked && automatic) deps.startAutoFanService()
                    deps.fanChanged()
                }
            }
        }

        val fanCard = m3.sectionWithSwitch(
            "Fan", fanPowerSwitch,
            glyph = Icons.FAN,
            supporting = "Fan speed and fan curve"
        ).apply {
            // The fan itself, turning as fast as the real one is.
            PhoneHero.preview(context, PhoneScene.Shot.FAN)?.let { addView(it.view) }
        }

        // ---- Fan curve: inside the Fan section, since none of it does anything with the fan off.
        val curveCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(m3.row(
                title = "Automatic fan control",
                supporting = "Adjust fan speed by temperature",
                glyph = Icons.AUTO_FAN,
                trailing = autoCurveCheck
            ))
            addView(m3.block("Preset curves").apply {
                addView(curveStatusText)
                addView(modeRow)
            })
        }

        fanCard.addView(curveCard)
        applyFanEnabledState(deps.getFanPowerEnabled())

        fanCard.addView(DevicePartsUi.fanOptions(context, fanPowerSwitch))
        container.addView(fanCard)

        // Join each run of rows into one connected block.

        m3.connectRows(container)

        m3.tintWidgets(container)

        return Refs(
            curveStatusText = curveStatusText,
            fanLevel = { shownLevel },
            fanPowerSwitch = fanPowerSwitch,
            setFanPowerChecked = { checked ->
                if (fanPowerSwitch.isChecked != checked) {
                    settingSwitches = true
                    fanPowerSwitch.isChecked = checked
                    settingSwitches = false
                }
            },
            setAutoCurveChecked = { checked ->
                if (autoCurveCheck.isChecked != checked) {
                    settingSwitches = true
                    autoCurveCheck.isChecked = checked
                    settingSwitches = false
                }
            },
            syncFanLevel = { level ->
                // Only when the user has left it alone long enough that no pass can still be
                // carrying a reading from before a press.
                val settled = android.os.SystemClock.uptimeMillis() - lastFanTouchAt >
                    FAN_TOUCH_SETTLE_MS
                if (!settingFanLevel && settled) shownLevel = level.coerceIn(0, MAX_LEVEL)
            },
            stepFanLevel = { by ->
                // Games, fast charging and the performance modes keep it from going below this.
                val held = com.elitedarkkaiser.redmagic.parts.CoolingOverrides.floor
                val level = maxOf(shownLevel, held)
                // Never to 0, which is the fan stopped: that is what the power button is for.
                val to = if (by < 0) maxOf(level + by, minOf(level, 1)) else minOf(level + by, MAX_LEVEL)
                if (deps.getAutoFanCurveEnabled()) {
                    UiToast.info(context, "Automatic fan control sets the speed")
                } else if (to < held) {
                    UiToast.info(context, "Automatic cooling holds level $held")
                } else if (to != level) {
                    com.elitedarkkaiser.redmagic.saveLastFanLevelStorage(context, to)
                    settingFanLevel = true
                    lastFanTouchAt = android.os.SystemClock.uptimeMillis()
                    shownLevel = to
                    writeFanLevel(to)
                }
            },
            refreshCurveSelection = ::refreshCurveSelection,
            setCurveControlsEnabled = ::setCurveControlsEnabled,
            applyFanEnabledState = ::applyFanEnabledState
        )
    }

    private fun curveStatusFor(curve: String, auto: Boolean): String {
        val label = curve.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
        return if (auto) "Automatic" else "$label · manual"
    }

}

