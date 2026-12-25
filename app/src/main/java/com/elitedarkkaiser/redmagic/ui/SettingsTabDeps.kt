package com.elitedarkkaiser.redmagic.ui

import android.app.Activity
import android.widget.LinearLayout
import com.elitedarkkaiser.redmagic.ui.backgrounds.BackgroundType

data class SettingsTabDeps(
    val scrollTabContainer: () -> LinearLayout,
    /** The host, for the colour picker: [M3Dialog.show] needs a window to attach to. */
    val activity: () -> Activity,
    /** Switches the theme mode in place and repaints the tabs. */
    val restartForTheme: () -> Unit,
    /** Swaps the bottom bar between the floating pill and the docked one, live. */
    val onBarStyleChanged: (Boolean) -> Unit,
    /** Turns the top and bottom edge blur on or off, live. */
    val onEdgeBlurChanged: (Boolean) -> Unit,
    /** Updates the animated background's live Compose state; no Activity recreate needed. */
    val onBackgroundAnimationChanged: (BackgroundType) -> Unit,
    /** Rebuilds every tab's Views in place with the new surface colours; no Activity recreate. */
    val onPureBlackChanged: () -> Unit,
    /**
     * Regenerates the palette and redraws every tab with it. Dynamic colour and the picked seed
     * both go through here.
     */
    val onPaletteChanged: () -> Unit,

    val getUseFahrenheit: () -> Boolean,
    val setUseFahrenheit: (Boolean) -> Unit,
    val saveUseFahrenheit: (Boolean) -> Unit,
    /** Re-reads temperature immediately so the temperature shown reflects the new unit
     *  without waiting for the next timed poll. */
    val refreshStatus: () -> Unit,
    /** Restarts the three background polls so a changed period takes effect now, not on the next
     *  tick of the old one. */
    val onRefreshIntervalsChanged: () -> Unit
)
