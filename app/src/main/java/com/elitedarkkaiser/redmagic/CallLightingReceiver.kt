package com.elitedarkkaiser.redmagic

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.TelephonyManager

class CallLightingReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
        if (!CallLightingState.isEnabled(context)) return

        if (HardwareServiceActions.startCallLighting(context)) return
        // Not as a foreground service from here, but it may still be let run for the call.
        runCatching { context.startService(Intent(context, CallLightingService::class.java)) }
    }
}
