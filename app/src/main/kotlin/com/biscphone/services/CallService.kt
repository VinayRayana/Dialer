package com.biscphone.services

import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.InCallService
import com.biscphone.commons.extensions.canUseFullScreenIntent
import com.biscphone.commons.extensions.hasPermission
import com.biscphone.commons.helpers.PERMISSION_POST_NOTIFICATIONS
import com.biscphone.activities.CallActivity
import com.biscphone.extensions.config
import com.biscphone.extensions.isOutgoing
import com.biscphone.extensions.keyguardManager
import com.biscphone.extensions.powerManager
import com.biscphone.helpers.CallManager
import com.biscphone.helpers.CallNotificationManager
import com.biscphone.helpers.NoCall
import com.biscphone.models.Events
import org.greenrobot.eventbus.EventBus

class CallService : InCallService() {
    private lateinit var callNotificationManager: CallNotificationManager

    override fun onCreate() {
        super.onCreate()
        callNotificationManager = CallNotificationManager(this)
    }

    private val callListener = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) {
            super.onStateChanged(call, state)
            if (state == Call.STATE_DISCONNECTED || state == Call.STATE_DISCONNECTING) {
                if (!CallManager.hasOtherLiveCalls(excluding = call)) {
                    callNotificationManager.cancelNotification()
                } else {
                    callNotificationManager.setupNotification(lowPriority = true)
                }
            } else {
                callNotificationManager.setupNotification(lowPriority = state != Call.STATE_RINGING)
            }
        }
    }

    override fun onCallAdded(call: Call) {
        super.onCallAdded(call)
        CallManager.onCallAdded(call)
        CallManager.inCallService = this
        call.registerCallback(callListener)

        val isIncoming = !call.isOutgoing()
        val isDeviceLocked = !powerManager.isInteractive || keyguardManager.isDeviceLocked

        if (!isIncoming) {
            // Outgoing calls always open the full-screen caller screen immediately
            callNotificationManager.setupNotification(lowPriority = true)
            try {
                startActivity(CallActivity.getStartIntent(this))
            } catch (_: Throwable) {
                callNotificationManager.setupNotification(lowPriority = false)
            }
        } else if (CallActivity.isActivityVisible) {
            // Call waiting: user is already on the caller screen; CallActivity transitions directly
            callNotificationManager.setupNotification(lowPriority = true)
        } else {
            // Incoming (locked): high priority (FSI)
            // Incoming (unlocked): if user opted into fullscreen, launch CallActivity; otherwise
            // post high-priority CallStyle notification so ColorOS 17 Live Alerts displays the native capsule
            val lowPriority = !isDeviceLocked && config.alwaysShowFullscreen
            callNotificationManager.setupNotification(lowPriority)
            if (
                lowPriority
                || !hasPermission(PERMISSION_POST_NOTIFICATIONS)
                || !canUseFullScreenIntent()
            ) {
                try {
                    startActivity(CallActivity.getStartIntent(this))
                } catch (_: Throwable) {
                    callNotificationManager.setupNotification(lowPriority = false)
                }
            }
        }
    }

    override fun onCallRemoved(call: Call) {
        super.onCallRemoved(call)
        try {
            call.unregisterCallback(callListener)
        } catch (_: Throwable) {
        }
        val wasPrimaryCall = call == CallManager.getPrimaryCall()
        CallManager.onCallRemoved(call)
        if (CallManager.getPhoneState() == NoCall) {
            CallManager.inCallService = null
            callNotificationManager.cancelNotification()
        } else {
            callNotificationManager.setupNotification(lowPriority = true)
            if (wasPrimaryCall && CallActivity.isActivityVisible) {
                try {
                    startActivity(CallActivity.getStartIntent(this))
                } catch (_: Throwable) {
                }
            }
        }

        EventBus.getDefault().post(Events.RefreshCallLog)
    }

    override fun onCallAudioStateChanged(audioState: CallAudioState?) {
        super.onCallAudioStateChanged(audioState)
        if (audioState != null) {
            CallManager.onAudioStateChanged(audioState)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        callNotificationManager.cancelNotification()
    }
}
