package com.elitedarkkaiser.redmagic

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.telephony.PhoneStateListener
import android.telephony.TelephonyManager
import com.elitedarkkaiser.redmagic.state.LedState

@Suppress("DEPRECATION")
class CallLightingService : Service() {

    companion object {
        @Volatile var running = false
            private set

        /** Up with its notification, which is what lets it stay. */
        @Volatile var noticed = false
            private set
    }

    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private var telephonyManager: TelephonyManager? = null
    private var lastState: Int = TelephonyManager.CALL_STATE_IDLE

    private val phoneListener = object : PhoneStateListener() {
        override fun onCallStateChanged(state: Int, phoneNumber: String?) {
            handleCallState(state)
        }
    }

    /** False when READ_PHONE_STATE was missing, so onDestroy knows there is nothing to unregister. */
    private var listening = false

    override fun onCreate() {
        super.onCreate()
        running = true
        // Brought up by a call, it may be refused. It then does without for as long as it is let.
        noticed = AppNotice.hold(this, stopIfRefused = false)
        telephonyManager = getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager

        // Guarded, and never allowed to throw. listen() needs the runtime READ_PHONE_STATE grant,
        // and without it, it raises SecurityException from onCreate -- which Android turns into
        // "Unable to create service", taking the whole app down. A service that cannot watch the
        // phone should do nothing, not crash; CallLightingPermission is what gets the grant.
        if (CallLightingPermission.granted(this)) {
            startListening()
            return
        }

        // Started at boot, or restored by another service, with nobody here to answer a prompt.
        // Try the root grant and pick listening up if it takes; otherwise this service simply
        // watches nothing until the user switches call lighting on and is asked properly.
        Thread {
            if (CallLightingPermission.grantWithRoot(this)) {
                handler.post { startListening() }
            } else {
                android.util.Log.w("RedmagicCallLighting", "no READ_PHONE_STATE; not watching calls")
            }
        }.start()
    }

    private fun startListening() {
        if (listening) return
        listening = runCatching {
            telephonyManager?.listen(phoneListener, PhoneStateListener.LISTEN_CALL_STATE)
            true
        }.getOrElse {
            android.util.Log.w("RedmagicCallLighting", "could not listen for call state: $it")
            false
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!noticed) noticed = AppNotice.hold(this, stopIfRefused = false)
        handleCallState(lastState)
        if (CallLightingState.isEnabled(this)) return START_STICKY
        AppNotice.end(this)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        // Without its notice Android may end this in the middle of a call, and may not let it back
        // in time for the end of it: the fan and the lights are given back now.
        if (!noticed) endCall()
        running = false
        noticed = false
        if (listening) {
            runCatching { telephonyManager?.listen(phoneListener, PhoneStateListener.LISTEN_NONE) }
        }
        AppNotice.released(this)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun handleCallState(state: Int) {
        lastState = state
        if (state == TelephonyManager.CALL_STATE_IDLE || !CallLightingState.isEnabled(this)) {
            endCall()
            return
        }
        CallLightingState.setActive(this, true)
        // Charging, or an open page, keeps the lights. The fan is paused all the same.
        if (LedOwnership.canCallApply(this)) {
            if (state == TelephonyManager.CALL_STATE_RINGING) applyIncomingProfile() else applyConnectedProfile()
        }
        if (CallLightingState.shouldPauseFanDuringCalls(this)) pauseFan() else giveFanBack()
    }

    private fun endCall() {
        if (!CallLightingState.isActive(this)) return
        val hadLights = LedOwnership.canCallApply(this)
        giveFanBack()
        CallLightingState.setActive(this, false)
        // A game that is still going sets its fan level and its lights again.
        GameModeActions.refresh(this)
        if (hadLights) restorePreviousLedOwner()
    }

    private fun pauseFan() {
        if (!CallLightingState.fanPaused(this)) {
            CallLightingState.savePreCallFanState(
                context = this,
                enabled = HardwareController.isFanEnabled(),
                level = HardwareController.readFanLevel() ?: 0
            )
            CallLightingState.setFanPaused(this, true)
        }
        stopFan()
        // Once more, for anything that was setting the fan just as the call came in.
        handler.postDelayed({ if (CallLightingState.fanPaused(this)) stopFan() }, 750L)
    }

    private fun stopFan() {
        HardwareController.setFanLevel(0)
        HardwareController.enableFan(false)
    }

    private fun giveFanBack() {
        if (!CallLightingState.fanPaused(this)) return
        CallLightingState.setFanPaused(this, false)
        CallLightingState.restorePreCallFanState(this)
        if (isAutoFanEnabledStorage(this)) HardwareServiceActions.resumeAutoFan(this)
    }

    private fun applyIncomingProfile() {
        applyProfile(
            fan = CallLightingState.readLed(
                this,
                CallLightingState.INCOMING_FAN_ENABLED_KEY,
                CallLightingState.INCOMING_FAN_EFFECT_KEY,
                CallLightingState.INCOMING_FAN_COLOR_KEY,
                "flashing",
                5
            ),
            logo = CallLightingState.readLed(
                this,
                CallLightingState.INCOMING_LOGO_ENABLED_KEY,
                CallLightingState.INCOMING_LOGO_EFFECT_KEY,
                CallLightingState.INCOMING_LOGO_COLOR_KEY,
                "flashing",
                1
            ),
            shoulder = CallLightingState.readLed(
                this,
                CallLightingState.INCOMING_SHOULDER_ENABLED_KEY,
                CallLightingState.INCOMING_SHOULDER_EFFECT_KEY,
                CallLightingState.INCOMING_SHOULDER_COLOR_KEY,
                "flashing",
                8
            )
        )
    }

    private fun applyConnectedProfile() {
        applyProfile(
            fan = CallLightingState.readLed(
                this,
                CallLightingState.CONNECTED_FAN_ENABLED_KEY,
                CallLightingState.CONNECTED_FAN_EFFECT_KEY,
                CallLightingState.CONNECTED_FAN_COLOR_KEY,
                "steady",
                5
            ),
            logo = CallLightingState.readLed(
                this,
                CallLightingState.CONNECTED_LOGO_ENABLED_KEY,
                CallLightingState.CONNECTED_LOGO_EFFECT_KEY,
                CallLightingState.CONNECTED_LOGO_COLOR_KEY,
                "steady",
                1
            ),
            shoulder = CallLightingState.readLed(
                this,
                CallLightingState.CONNECTED_SHOULDER_ENABLED_KEY,
                CallLightingState.CONNECTED_SHOULDER_EFFECT_KEY,
                CallLightingState.CONNECTED_SHOULDER_COLOR_KEY,
                "steady",
                8
            )
        )
    }

    private fun applyProfile(fan: LedState, logo: LedState, shoulder: LedState) {
        LedPreview.apply(LiveLedPreview.Zone.FAN, fan)
        LedPreview.apply(LiveLedPreview.Zone.LOGO, logo)
        LedPreview.apply(LiveLedPreview.Zone.SHOULDER, shoulder)
    }

    private fun restorePreviousLedOwner() {
        if (ChargingLedState.isEnabled(this) && ChargingLedState.isChargingNow(this)) {
            ChargingLedState.setActive(this, true)
            ChargingLedState.applyChargingProfile(this)
            return
        }

        HardwareServiceActions.restoreNormalLights(this)
    }
}

