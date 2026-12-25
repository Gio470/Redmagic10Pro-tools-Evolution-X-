package com.elitedarkkaiser.redmagic.ui

import android.app.Activity
import android.widget.LinearLayout

data class SoftwareTabDeps(
    val scrollTabContainer: () -> LinearLayout,
    /** The host, for the pages and dialogs the Software tab opens. */
    val activity: () -> Activity,
    /** Whether the stock system is there, with a tab of its own for its tweaks. */
    val redMagicOs: Boolean,
    /** The settings the tab was built from have since been replaced. */
    val rebuild: () -> Unit
)

