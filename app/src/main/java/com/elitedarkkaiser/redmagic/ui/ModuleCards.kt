package com.elitedarkkaiser.redmagic.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.elitedarkkaiser.redmagic.xposed.GameAssistSettings
import com.elitedarkkaiser.redmagic.xposed.WindowModConfig
import com.elitedarkkaiser.redmagic.xposed.WindowModSettings
import com.google.android.material.materialswitch.MaterialSwitch
import kotlin.math.roundToInt

/**
 * The Floating windows and GameAssist pages of the RedMagic OS tab ([RedMagicOsTabUi]). The window
 * fixes are ported from github.com/Gio470/FixRedMagicWindow.
 *
 * Every control writes to [WindowModSettings] or [GameAssistSettings], which the hooks read back,
 * so a change applies to the next window with no reboot. Turning the module on in LSPosed does
 * need one.
 */
object ModuleCards {
    internal fun masterCard(
        context: Context,
        m3: M3,
        onChanged: (Boolean) -> Unit
    ): LinearLayout = m3.row(
        title = "Floating window tweaks",
        supporting = "Master switch for everything below.",
        glyph = Icons.WINDOW,
        trailing = M3.MasterSwitch.mark(MaterialSwitch(context).apply {
            isChecked = WindowModSettings.getEnabled(context)
            setOnCheckedChangeListener { _, checked -> onChanged(checked) }
        })
    )

    internal fun fixesCard(context: Context, m3: M3): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )

            addView(m3.row(
                title = "Keep minimised windows usable",
                supporting = "Keeps it a window, not a tap-to-restore bubble",
                glyph = Icons.WINDOW_MIN,
                trailing = MaterialSwitch(context).apply {
                    isChecked = WindowModSettings.getKeepMiniInteractive(context)
                    setOnCheckedChangeListener { _, checked ->
                        WindowModSettings.setKeepMiniInteractive(context, checked)
                        push(context)
                    }
                }
            ))

            addView(m3.row(
                title = "Keep windows where you drop them",
                supporting = "Leaves a dragged window where you drop it",
                glyph = Icons.DROP_POSITION,
                trailing = MaterialSwitch(context).apply {
                    isChecked = WindowModSettings.getKeepDropPosition(context)
                    setOnCheckedChangeListener { _, checked ->
                        WindowModSettings.setKeepDropPosition(context, checked)
                        push(context)
                    }
                }
            ))

            addView(m3.row(
                title = "Allow windows off screen",
                supporting = "Lets a window hang over the edge instead of snapping back",
                glyph = Icons.OFFSCREEN,
                trailing = MaterialSwitch(context).apply {
                    isChecked = WindowModSettings.getAllowOffscreen(context)
                    setOnCheckedChangeListener { _, checked ->
                        WindowModSettings.setAllowOffscreen(context, checked)
                        push(context)
                    }
                }
            ))

            addView(m3.row(
                title = "No drag to split screen",
                supporting = "Dragging to an edge stops flipping into split screen",
                glyph = Icons.SPLIT,
                trailing = MaterialSwitch(context).apply {
                    isChecked = WindowModSettings.getNoDragToSplit(context)
                    setOnCheckedChangeListener { _, checked ->
                        WindowModSettings.setNoDragToSplit(context, checked)
                        push(context)
                    }
                }
            ))
        }

    /**
     * The limit is stored as a count, with 0 meaning unlimited — so the "Unlimited" switch and the
     * slider are two views of one value rather than two settings that could disagree.
     */
    internal fun limitCard(
        context: Context,
        m3: M3,
        onStatus: MutableList<(Map<String, String>?) -> Unit>
    ): LinearLayout {
        val saved = WindowModSettings.getWindowLimit(context)
        var lastChosen = if (saved > 0) saved else 4

        lateinit var valueLabel: TextView
        lateinit var slider: ComposeSlider
        lateinit var unlimitedSwitch: MaterialSwitch

        fun render() {
            val unlimited = unlimitedSwitch.isChecked
            slider.isEnabled = !unlimited
            slider.view.alpha = if (unlimited) 0.4f else 1f
            valueLabel.text = if (unlimited) {
                "No limit"
            } else {
                val n = slider.value.roundToInt()
                if (n == 1) "1 window" else "$n windows"
            }
        }

        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )

            addView(m3.row(
                title = "Allow any app",
                supporting = "Floating mode for every app, not just supported ones",
                glyph = Icons.ANY_APP,
                trailing = MaterialSwitch(context).apply {
                    isChecked = WindowModSettings.getAllowAnyApp(context)
                    setOnCheckedChangeListener { _, checked ->
                        WindowModSettings.setAllowAnyApp(context, checked)
                        push(context)
                    }
                }
            ))

            addView(m3.block("Limit").apply {
                unlimitedSwitch = MaterialSwitch(context).apply {
                    isChecked = saved <= 0
                }

                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(TextView(context).apply {
                        text = "Unlimited windows"
                        m3.styleText(this, M3.Type.bodyLarge, m3.onSurface)
                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    addView(unlimitedSwitch)
                })

                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, m3.dp(M3.Space.md), 0, 0)
                    addView(TextView(context).apply {
                        text = "Maximum"
                        m3.styleText(this, M3.Type.labelLarge, m3.onSurfaceVariant)
                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    valueLabel = TextView(context).apply {
                        m3.styleText(this, M3.Type.labelLarge, m3.onSurface)
                    }
                    addView(valueLabel)
                })

                slider = ComposeSlider(
                    context = context,
                    initialValue = lastChosen.toFloat(),
                    initialValueRange = WindowModConfig.MIN_WINDOW_LIMIT.toFloat()..WindowModConfig.MAX_WINDOW_LIMIT.toFloat(),
                    initialSteps = WindowModConfig.MAX_WINDOW_LIMIT - WindowModConfig.MIN_WINDOW_LIMIT - 1,
                    onValueChange = { raw ->
                        lastChosen = raw.roundToInt()
                        render()
                    },
                    onValueChangeFinished = {
                        WindowModSettings.setWindowLimit(context, lastChosen)
                        push(context)
                    }
                )
                addView(slider.view, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = m3.dp(4) })

                val notice = TextView(context).apply {
                    text = "Checking…"
                    m3.styleText(this, M3.Type.bodySmall, m3.onSurfaceVariant)
                    setPadding(0, m3.dp(M3.Space.sm), 0, 0)
                }
                addView(notice)

                // The cap is the one option that can be defeated by the ROM rather than by setup:
                // it needs a window count the ROM does not publish, so when the search comes up
                // empty say so here instead of leaving a slider that quietly does nothing.
                val copyDump = m3.button("Copy ROM details", M3.ButtonKind.Tonal).apply {
                    visibility = View.GONE
                }
                addView(copyDump, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = m3.dp(M3.Space.xs) })

                onStatus += { status ->
                    val counter = status?.get("limit_counter")
                    val members = status?.get("limit_members")
                    notice.text = when {
                        status == null || counter == null ->
                            "The limit needs the module on."
                        counter == "none" ->
                            "The limit can't work on this version. Windows stay unlimited."
                        else -> ""
                    }
                    if (members != null) {
                        copyDump.visibility = View.VISIBLE
                        copyDump.setOnClickListener {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE)
                                as ClipboardManager
                            cm.setPrimaryClip(
                                ClipData.newPlainText("RedMagic window API", members)
                            )
                            Toast.makeText(context, "ROM details copied", Toast.LENGTH_SHORT).show()
                        }
                    }
                }

                unlimitedSwitch.setOnCheckedChangeListener { _, checked ->
                    WindowModSettings.setWindowLimit(context, if (checked) 0 else lastChosen); push(context)
                    render()
                }
                render()
            })
        }
    }

    /**
     * GameAssist ("Game Helper") and GameSpace tweaks, ported from khanhnguyen9872/NubiaToolkit.
     *
     * The upstream module leaves "Force Stop on Apply" as a switch that defaults off, so most
     * toggles there silently do nothing until the user notices and relaunches GameAssist/GameSpace
     * by hand. There is no such switch here: [pushGameAssist] always force-stops the app a change
     * affects, right after writing it, so every toggle takes effect immediately.
     */
    internal fun gameAssistCard(context: Context, m3: M3): LinearLayout {
        lateinit var tweaks: LinearLayout
        lateinit var noKillSwitch: MaterialSwitch

        fun applyMaster(on: Boolean) {
            tweaks.visibility = if (on) View.VISIBLE else View.GONE
        }

        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
            addView(m3.row(
                title = "Enable GameAssist tweaks",
                supporting = "Master switch for everything below.",
                glyph = Icons.GAME_ASSIST,
                trailing = M3.MasterSwitch.mark(MaterialSwitch(context).apply {
                    isChecked = GameAssistSettings.getEnabled(context)
                    setOnCheckedChangeListener { _, checked ->
                        GameAssistSettings.setEnabled(context, checked)
                        applyMaster(checked)
                        pushGameAssist(
                            context, GameAssistSettings.PKG_GAME_ASSIST, GameAssistSettings.PKG_GAME_LAUNCHER
                        )
                    }
                })
            ))

            tweaks = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                )

                noKillSwitch = MaterialSwitch(context).apply {
                    isChecked = GameAssistSettings.getNoKill(context)
                    setOnCheckedChangeListener { _, checked ->
                        GameAssistSettings.setNoKill(context, checked)
                        pushGameAssist(context, GameAssistSettings.PKG_GAME_ASSIST)
                    }
                }
                addView(m3.row(
                    title = "Prevent automatic cleanup",
                    supporting = "Stops GameAssist force-closing background apps",
                    glyph = Icons.SHIELD,
                    trailing = noKillSwitch
                ))

                addView(m3.row(
                    title = "Global Game Mode",
                    supporting = "Treats every app as a game, not just GameAssist's list",
                    glyph = Icons.GLOBAL_GAME,
                    trailing = MaterialSwitch(context).apply {
                        isChecked = GameAssistSettings.getGlobalGameMode(context)
                        setOnCheckedChangeListener { _, checked ->
                            GameAssistSettings.setGlobalGameMode(context, checked)
                            pushGameAssist(context, GameAssistSettings.PKG_GAME_ASSIST)
                        }
                    }
                ))

                addView(m3.row(
                    title = "Hide Energy Cube",
                    supporting = "Hides the overlay. Also enables Prevent automatic cleanup",
                    glyph = Icons.HIDE,
                    trailing = MaterialSwitch(context).apply {
                        isChecked = GameAssistSettings.getHideEnergyCube(context)
                        setOnCheckedChangeListener { _, checked ->
                            GameAssistSettings.setHideEnergyCube(context, checked)
                            if (checked && !noKillSwitch.isChecked) {
                                noKillSwitch.isChecked = true // also flips GameAssistSettings.NoKill
                            }
                            pushGameAssist(context, GameAssistSettings.PKG_GAME_ASSIST)
                        }
                    }
                ))

                // GameAssist asks one question for both of these, and they need opposite answers.
                val superResolution = MaterialSwitch(context)
                val smallWindow = MaterialSwitch(context)
                addView(m3.row(
                    title = "Super Resolution",
                    supporting = "Upscaling on unsupported devices. Turns off Allow Small Window",
                    glyph = Icons.RESOLUTION,
                    trailing = superResolution.apply {
                        isChecked = GameAssistSettings.getSuperResolution(context)
                        setOnCheckedChangeListener { _, checked ->
                            GameAssistSettings.setSuperResolution(context, checked)
                            if (checked) smallWindow.isChecked = false
                            pushGameAssist(
                                context, GameAssistSettings.PKG_GAME_ASSIST, GameAssistSettings.PKG_GAME_LAUNCHER
                            )
                        }
                    }
                ))

                addView(m3.row(
                    title = "Remove watermark length limit",
                    supporting = "Removes the watermark text length limit",
                    glyph = Icons.WATERMARK,
                    trailing = MaterialSwitch(context).apply {
                        isChecked = GameAssistSettings.getWatermarkLength(context)
                        setOnCheckedChangeListener { _, checked ->
                            GameAssistSettings.setWatermarkLength(context, checked)
                            pushGameAssist(context, GameAssistSettings.PKG_GAME_LAUNCHER)
                        }
                    }
                ))

                addView(m3.row(
                    title = "Allow Small Window everywhere",
                    supporting = "Small-window mode for any app. Turns off Super Resolution",
                    glyph = Icons.SMALL_WINDOW,
                    trailing = smallWindow.apply {
                        isChecked = GameAssistSettings.getSmallWindow(context)
                        setOnCheckedChangeListener { _, checked ->
                            GameAssistSettings.setSmallWindow(context, checked)
                            if (checked) superResolution.isChecked = false
                            pushGameAssist(context, GameAssistSettings.PKG_GAME_ASSIST)
                        }
                    }
                ))
            }
            addView(tweaks)
            applyMaster(GameAssistSettings.getEnabled(context))
        }
    }

    /**
     * Mirrors GameAssist/GameSpace settings into the file their hooks read, then force-stops
     * [packages] so the change applies immediately -- built in, not a setting; see [gameAssistCard].
     */
    private fun pushGameAssist(context: Context, vararg packages: String) {
        Thread {
            GameAssistSettings.pushToDevice(context)
            GameAssistSettings.forceStop(*packages)
        }.start()
    }

    /** Mirrors a changed setting into the file the hooks read. Root shell, so off the main thread. */
    internal fun push(context: Context) {
        Thread { WindowModSettings.pushToDevice(context) }.start()
    }
}
