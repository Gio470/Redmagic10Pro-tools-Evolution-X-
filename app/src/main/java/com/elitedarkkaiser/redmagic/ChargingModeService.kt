package com.elitedarkkaiser.redmagic

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.IBinder

/** Up while Charging is switched on: only a running service hears of the charger. */
class ChargingModeService : Service() {

    companion object {
        @Volatile var running = false
            private set
    }

    private var lastEnabled: Boolean? = null
    private var lastCharging: Boolean? = null
    private var listening = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent?) {
            evaluateChargingState(force = false)
        }
    }

    override fun onCreate() {
        super.onCreate()
        running = true
        if (!AppNotice.hold(this)) return
        ChargingLedRecovery.repairStaleChargingOwnership(this)

        registerReceiver(receiver, IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_BATTERY_CHANGED)
        })
        listening = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!listening) return START_NOT_STICKY
        evaluateChargingState(force = true)
        if (ChargingLedState.isEnabled(this)) return START_STICKY
        AppNotice.end(this)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running = false
        if (listening) runCatching { unregisterReceiver(receiver) }
        AppNotice.released(this)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun evaluateChargingState(force: Boolean) {
        val enabled = ChargingLedState.isEnabled(this)
        val charging = ChargingLedState.isChargingNow(this)

        if (!force && lastEnabled == enabled && lastCharging == charging) {
            return
        }

        lastEnabled = enabled
        lastCharging = charging

        if (enabled && charging) {
            if (!ChargingLedState.isActive(this) || force) {
                ChargingLedState.setActive(this, true)
                ChargingLedState.applyChargingProfile(this)
            }
        } else {
            val wasActive = ChargingLedState.isActive(this)
            ChargingLedState.setActive(this, false)

            if (wasActive && !LedPreview.isActive) {
                HardwareController.turnOffAllLeds()
                // A call that is still going puts its own lights back.
                if (CallLightingState.isActive(this)) HardwareServiceActions.startCallLighting(this)
                GameModeActions.refresh(this)
                HardwareServiceActions.restoreNormalLights(this)
                HardwareServiceActions.enqueueFanLedRestore(this)
            }
        }
    }
}
