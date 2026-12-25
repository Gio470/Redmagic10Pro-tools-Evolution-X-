package com.elitedarkkaiser.redmagic

import android.content.Context

object LedScreenPolicy {
    fun blockNonChargingLedWriteIfScreenOff(context: Context, reason: String): Boolean {
        if (HardwareScreenPolicy.isScreenInteractive(context)) return false

        android.util.Log.i(
            "RedmagicLedPolicy",
            "Blocked non-charging LED write while screen is off: $reason"
        )

        if (!ChargingLedState.isEnabled(context) || !ChargingLedState.isChargingNow(context)) {
            HardwareController.turnOffAllLeds()
        }

        return true
    }
}
