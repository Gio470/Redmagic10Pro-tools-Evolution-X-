package com.elitedarkkaiser.redmagic

import android.content.Context

object DeviceScanActions {
    fun runBackgroundScan(context: Context) {
        if (hasDeviceCapabilityReportStorage(context)) return

        Thread {
            val report = DeviceCapabilityScanner.scan()
            saveDeviceCapabilityReportStorage(context, report)
        }.start()
    }
}
