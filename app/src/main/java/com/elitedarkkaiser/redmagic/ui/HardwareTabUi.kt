package com.elitedarkkaiser.redmagic.ui

import android.app.Activity
import android.content.Context
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.elitedarkkaiser.redmagic.HapticStrength
import com.elitedarkkaiser.redmagic.HardwareController
import com.elitedarkkaiser.redmagic.MasterSwitches
import com.google.android.material.materialswitch.MaterialSwitch

/** Physical controls: the Magic Key, shoulder triggers and haptic feedback. */
object HardwareTabUi {
    /** Fills the container and returns the line that says what the Magic Key does. */
    fun create(activity: Activity, deps: HardwareTabDeps): TextView {
        val container = deps.scrollTabContainer()
        val m3 = M3(activity)

        // ---- Magic Key ----------------------------------------------------------------------
        val magicKeyStatusLabel = TextView(activity)

        // Declared ahead of render(), which drives it, but built below where the section is.
        var magicKeySwitchRef: MaterialSwitch? = null
        // Set while render() is moving the switch to match the device, so the listener doesn't
        // read its own update back as a user toggle and re-apply it.
        var renderingMagicKeySwitch = false

        val magicKeyPage = MagicKeyUi(activity, onMode = { magicKeyStatusLabel.text = "Current: $it" }, onPick = { action ->
            com.elitedarkkaiser.redmagic.FreshInstallDefaults.keepUserChoice(activity, "magic_key")
            if (action == MagicKeyUi.Action.APP) deps.showMagicKeyAppPicker()
            else deps.applyMagicKeyMode(action.mode, magicKeyStatusLabel)
        })

        /** Redraws the master switch and the page from [mode], the label the device last reported. */
        fun render(mode: String) {
            val pkg = deps.savedMagicKeyAppPackage()?.takeIf { it.isNotBlank() }
            magicKeyPage.show(mode, pkg?.let(deps.resolveMagicKeyAppLabel), pkg)

            // "On" is simply "the key is not disabled". Set without firing the listener, or
            // rendering the result of a change would apply that change a second time.
            val on = mode.isNotEmpty() && mode != "Disabled" && mode != "Unknown"
            if (on) MasterSwitches.setLastMagicKeyMode(activity, mode)
            renderingMagicKeySwitch = true
            magicKeySwitchRef?.isChecked = on
            renderingMagicKeySwitch = false
        }

        magicKeyStatusLabel.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) {
                render(s?.toString()?.substringAfter("Current: ").orEmpty())
            }

            override fun beforeTextChanged(c: CharSequence?, a: Int, b: Int, d: Int) {}
            override fun onTextChanged(c: CharSequence?, a: Int, b: Int, d: Int) {}
        })

        // Off the main thread: reading the mode is a root shell round trip, and on the main thread
        // it held up the tab's first frame.
        Thread {
            val mode = deps.readMagicKeyModeLabel()
            activity.runOnUiThread {
                if (!activity.isDestroyed) {
                    magicKeyPage.ready()
                    magicKeySwitchRef?.isEnabled = true
                    magicKeyStatusLabel.text = "Current: $mode"
                }
            }
        }.start()

        val magicKeySwitch = MaterialSwitch(activity).apply {
            isEnabled = false
            setOnCheckedChangeListener { _, checked ->
                if (renderingMagicKeySwitch) return@setOnCheckedChangeListener
                com.elitedarkkaiser.redmagic.FreshInstallDefaults.keepUserChoice(activity, "magic_key")
                if (checked) {
                    // Back to whatever it last did. The device has one setting for both the action
                    // and "off", so switching off would otherwise lose the action entirely.
                    val mode = MasterSwitches.lastMagicKeyMode(activity)
                    val action = MagicKeyUi.Action.entries.firstOrNull { it.mode == mode }
                    if (action != null && action != MagicKeyUi.Action.APP) {
                        deps.applyMagicKeyMode(
                            action.mode, magicKeyStatusLabel
                        )
                    } else {
                        // The app it opened before, unless there was none or it is gone.
                        val pkg = deps.savedMagicKeyAppPackage()
                        if (action != null && !pkg.isNullOrBlank() &&
                            activity.packageManager.getLaunchIntentForPackage(pkg) != null
                        ) deps.launchAppWithMagicKey(pkg)
                        else deps.showMagicKeyAppPicker()
                    }
                } else {
                    deps.disableMagicKeyMode(magicKeyStatusLabel)
                }
            }
        }

        val magicKeyCard = m3.sectionWithSwitch(
            "Magic Key", magicKeySwitch,
            glyph = Icons.MAGIC_KEY,
            supporting = "Choose what the side slider does"
        ).apply { magicKeyPage.addTo(this) }
        magicKeySwitchRef = magicKeySwitch
        container.addView(magicKeyCard)
        // Off until the read above comes back.
        render("")

        // ---- Triggers -----------------------------------------------------------------------
        // Set while the switch is being put back after a refusal, so that isn't read back as a
        // second instruction.
        var correctingTriggerSwitch = false
        lateinit var triggerSwitch: MaterialSwitch
        triggerSwitch = MaterialSwitch(activity).apply {
            isChecked = deps.isTriggersEnabled()
            setOnCheckedChangeListener { _, checked ->
                if (correctingTriggerSwitch) return@setOnCheckedChangeListener
                com.elitedarkkaiser.redmagic.FreshInstallDefaults.keepUserChoice(activity, "triggers")
                if (checked) deps.enableTriggersAndService {
                    correctingTriggerSwitch = true
                    triggerSwitch.isChecked = false
                    correctingTriggerSwitch = false
                } else deps.disableTriggersAndService()
            }
        }

        val triggerCard = m3.sectionWithSwitch(
            "Triggers", triggerSwitch,
            glyph = Icons.TRIGGERS,
            supporting = "Map the shoulder triggers to quick actions"
        ).apply {
            val mapping = TextView(activity).apply {
                text = com.elitedarkkaiser.redmagic.TriggerSetupDialog.summary(activity)
            }
            addView(m3.row(
                title = "Trigger actions",
                supportingView = mapping,
                glyph = Icons.CONFIGURE,
                onClick = {
                    deps.showTriggerSetupDialog {
                        mapping.text = com.elitedarkkaiser.redmagic.TriggerSetupDialog.summary(activity)
                    }
                }
            ))
            addView(m3.row(
                title = "Intent Unlock",
                supporting = "Needs quick taps before a trigger works",
                glyph = Icons.UNLOCK,
                trailing = prefSwitch(activity, "intent_unlock_right_trigger") { checked ->
                    Toast.makeText(
                        activity,
                        "Intent Unlock " + if (checked) "enabled" else "disabled",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            ))
            addView(m3.row(
                title = "Start with the phone",
                supporting = "Turn triggers on at startup",
                glyph = Icons.AUTOSTART,
                trailing = prefSwitch(activity, "triggers_auto_start") { checked ->
                    // Which turns them on, if they are not already.
                    if (checked) triggerSwitch.isChecked = true
                    Toast.makeText(
                        activity,
                        "Auto-start " + if (checked) "enabled" else "disabled",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            ))
        }
        container.addView(triggerCard)

        // ---- Haptics: its own section rather than a run of rows under a heading inside Triggers,
        // since it applies to the hardware generally and is what you come looking for by name.
        val hapticsSwitch = prefSwitch(activity, "haptics_enabled") { checked ->
            Toast.makeText(
                activity,
                "Haptics " + if (checked) "enabled" else "disabled",
                Toast.LENGTH_SHORT
            ).show()
        }
        val strengthChip = LedBrightnessUi.valueChip(activity, m3)

        val strengthSlider = ComposeSlider(
            context = activity,
            initialValue = HapticStrength.get(activity).toFloat(),
            initialValueRange = 0f..100f,
            onValueChange = { raw -> strengthChip.text = HapticStrength.label(LedBrightnessUi.rounded(raw)) },
            onValueChangeFinished = { raw ->
                val picked = LedBrightnessUi.rounded(raw)
                HapticStrength.set(activity, picked)
                // Fire one at the new strength so it can be judged by feel rather than by number.
                // On release only: a pulse per drag frame is a root shell per frame, which is what
                // made the fan slider stutter, and a continuous buzz tells you nothing anyway.
                if (picked > HapticStrength.OFF && hapticsSwitch.isChecked) {
                    Thread {
                        HardwareController.vibrate(
                            durationMs = 60,
                            gain = HapticStrength.scale(220, picked)
                        )
                    }.start()
                }
            },
            onValueRendered = { raw -> strengthChip.text = HapticStrength.label(LedBrightnessUi.rounded(raw)) }
        )

        val strengthBlock = m3.block().apply {
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(TextView(activity).apply {
                    text = "Strength"
                    m3.styleText(this, M3.Type.labelLarge, m3.onSurfaceVariant)
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(strengthChip)
            })
            addView(strengthSlider.view, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, 0, 0, m3.dp(4))
                addView(TextView(activity).apply {
                    text = "Off"
                    m3.styleText(this, M3.Type.labelMedium, m3.onSurfaceVariant)
                    layoutParams = LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                    )
                })
                addView(TextView(activity).apply {
                    text = "Max"
                    m3.styleText(this, M3.Type.labelMedium, m3.onSurfaceVariant)
                    gravity = Gravity.END
                    layoutParams = LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                    )
                })
            })
        }

        val hapticsCard = m3.sectionWithSwitch(
            "Haptics", hapticsSwitch,
            glyph = Icons.HAPTICS,
            supporting = "Vibrate when a trigger fires"
        ).apply {
            addView(strengthBlock)
            addView(m3.row(
                title = "Test haptic",
                supporting = "Test the vibration",
                glyph = Icons.TEST,
                onClick = { deps.testHaptic() }
            ))
        }
        container.addView(hapticsCard)

        // Join each run of rows into one connected block.
        m3.connectRows(container)
        m3.tintWidgets(container)

        return magicKeyStatusLabel
    }

    /** A switch bound to a preference, for [M3.row]'s trailing slot. */
    private fun prefSwitch(
        activity: Activity,
        key: String,
        onChanged: (Boolean) -> Unit
    ): MaterialSwitch {
        val prefs = activity.getSharedPreferences("triggers", Context.MODE_PRIVATE)
        return MaterialSwitch(activity).apply {
            isChecked = prefs.getBoolean(key, false)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean(key, checked).apply()
                onChanged(checked)
            }
        }
    }
}

