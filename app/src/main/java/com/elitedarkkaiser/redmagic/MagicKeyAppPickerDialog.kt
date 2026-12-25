package com.elitedarkkaiser.redmagic

import android.app.Activity
import android.widget.TextView
import com.elitedarkkaiser.redmagic.ui.AppPicker

internal object MagicKeyAppPickerDialog {
    fun show(activity: Activity, statusLabel: TextView?, picked: (pkg: String, label: String) -> Unit) {
        val status = statusLabel ?: return
        AppPicker.show(activity,
            title = "Launch an app",
            supporting = "Pick the app the Magic Key opens.",
            mode = AppPicker.Mode.Single(savedMagicKeyAppPackageStorage(activity)) { app ->
                picked(app.packageName, app.label)
            },
            // Closed without a pick, the switch goes back to what the key really does.
            onClosed = { status.text = "Current: ${MagicKeyRuntime.mode(activity).label}" })
    }
}
