package com.elitedarkkaiser.redmagic.ui

import android.widget.LinearLayout

data class CoolingTabDeps(
    val scrollTabContainer: () -> LinearLayout,

    val getSelectedCurve: () -> String,
    val setSelectedCurve: (String) -> Unit,
    val setSelectedCurveSaved: (String) -> Unit,

    val getAutoFanCurveEnabled: () -> Boolean,
    val setAutoFanCurveEnabled: (Boolean) -> Unit,
    val setAutoFanEnabledSaved: (Boolean) -> Unit,

    /** The Fan card's master switch -- separate from the per-level
     *  on/off HardwareController.setFanLevel(0) already does, this is the whole card's own switch. */
    val getFanPowerEnabled: () -> Boolean,
    val setFanPowerEnabled: (Boolean) -> Unit,
    val saveFanPowerEnabled: (Boolean) -> Unit,

    val startAutoFanService: () -> Unit,
    val stopAutoFanService: () -> Unit,
    val refreshStatus: () -> Unit,
    /** The same after a write to the fan, and again once it has had time to change speed. */
    val fanChanged: () -> Unit,
    val updateManualCurveUiState: () -> Unit
)
