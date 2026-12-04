package com.elitedarkkaiser.redmagic

import android.os.Build

/** What the app needs to know about the phone it is on: its model, and whether it is a 10 Pro. */
data class DeviceCapabilityReport(
    val model: String,
    val marketName: String,
    val isRedMagic10Pro: Boolean
)

object DeviceCapabilityScanner {
    private fun prop(name: String): String {
        return RootShell.execForOutput("getprop $name")?.trim().orEmpty()
    }

    fun scan(): DeviceCapabilityReport {
        val model = Build.MODEL.orEmpty().ifBlank { prop("ro.product.model") }
        val marketName = prop("ro.product.marketname")
        return DeviceCapabilityReport(
            model = model,
            marketName = marketName,
            isRedMagic10Pro = DeviceCompatibility.isRedMagic10Pro(model, marketName)
        )
    }
}
