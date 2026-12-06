package com.elitedarkkaiser.redmagic

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return

        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_USER_UNLOCKED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return

        com.elitedarkkaiser.redmagic.gametrigger.TriggerRuntimeService.sync(context)
        MagicKeyRuntime.sync(context)
        com.elitedarkkaiser.redmagic.parts.PartsRuntime.sync(context)
        // The module GMS Optimizer came from applied it at every boot. So does this, off this
        // thread, if the switch is on.
        GmsOptimizerKeeper.sync(context)
        // A restart, and an update of the app, both clear the notification shade.
        QuickControls.sync(context)

        HardwareServiceActions.startChargingMode(context)
        // The lights that were on come back on, and the colour rotation starts again.
        HardwareServiceActions.ensureFanLed(context)
        if (CallLightingState.isEnabled(context)) {
            HardwareServiceActions.startCallLighting(context)
        }
    }

}

