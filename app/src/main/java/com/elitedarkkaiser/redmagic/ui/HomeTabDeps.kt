package com.elitedarkkaiser.redmagic.ui

import android.widget.LinearLayout

data class HomeTabDeps(
    val scrollTabContainer: () -> LinearLayout,
    /** Opens a Hardware card's page, by the card's title, or just the tab while it has none to open. */
    val openFeature: (String) -> Unit,
    val isRedMagic10Pro: () -> Boolean,
    val deviceCompatModelSummary: () -> String,
    /** Null until that has been looked at. */
    val hasRootAccess: () -> Boolean?,
    val recheckDeviceCompatibility: () -> Unit,
    /** Switches a light: 0 the fan's, 1 the logo's, 2 the triggers'. */
    val setLight: (Int, Boolean) -> Unit,
    /** Holds the fan at a level, or 0 for off, and then calls back on the main thread. */
    val setFan: (Int, () -> Unit) -> Unit,
    /** The level the fan last ran at. */
    val lastFanLevel: () -> Int
)
