package com.elitedarkkaiser.redmagic.ui

import android.widget.LinearLayout
import android.widget.TextView

data class HardwareTabDeps(
    val scrollTabContainer: () -> LinearLayout,

    val showTriggerSetupDialog: (onChanged: () -> Unit) -> Unit,
    /** Returns at once; told on the main thread if it could not be done. */
    val enableTriggersAndService: (refused: () -> Unit) -> Unit,
    val disableTriggersAndService: () -> Unit,
    val isTriggersEnabled: () -> Boolean,
    val testHaptic: () -> Unit,

    // Magic Key.
    val readMagicKeyModeLabel: () -> String,
    val applyMagicKeyMode: (String, TextView) -> Unit,
    val disableMagicKeyMode: (TextView) -> Unit,
    val resolveMagicKeyAppLabel: (String?) -> String,
    val savedMagicKeyAppPackage: () -> String?,
    val showMagicKeyAppPicker: () -> Unit,
    val launchAppWithMagicKey: (pkg: String) -> Unit
)

