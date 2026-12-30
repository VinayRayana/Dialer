package com.biscphone.services

import android.provider.Settings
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
import com.biscphone.helpers.CallOverlayManager
import com.biscphone.helpers.NoCall
import com.biscphone.models.Events
import org.greenrobot.eventbus.EventBus

class CallService : InCallService() {
    private val callNotificationManager by lazy { CallNotificationManager(this) }
    private val callOverlayManager by lazy { CallOverlayManager(this) }

    private val callListener = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) {
            super.onStateChanged(call, state)
            if (state == Call.STATE_DISCONNECTED || state == Call.STATE_DISCONNECTING) {
                callNotificationManager.cancelNotification()
                callOverlayManager.hideOverlay()
            } else {
                val isDeviceLocked = !powerManager.isInteractive || keyguardManager.isDeviceLocked
                val showOverlay = state == Call.STATE_RINGING &&
                    Settings.canDrawOverlays(this@CallService) &&
                    !CallActivity.isActivityVisible &&
                    !isDeviceLocked &&
                    !config.alwaysShowFullscreen
                callNotificationManager.setupNotification(lowPriority = showOverlay || state != Call.STATE_RINGING)
                if (showOverlay) {
                    callOverlayManager.showOverlay()
                }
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
        val hasOverlayPermission = Settings.canDrawOverlays(this)

        if (!isIncoming) {
            // Outgoing calls should always switch immediately to the full-screen caller screen
            callOverlayManager.hideOverlay()
            callNotificationManager.setupNotification(lowPriority = true)
            try {
                startActivity(CallActivity.getStartIntent(this))
            } catch (_: Exception) {
                callNotificationManager.setupNotification(lowPriority = false)
            }
        } else if (CallActivity.isActivityVisible) {
            // Call waiting: user is already on the caller screen; CallActivity will transition directly
            callOverlayManager.hideOverlay()
            callNotificationManager.setupNotification(lowPriority = true)
        } else if (hasOverlayPermission && !isDeviceLocked && !config.alwaysShowFullscreen) {
            // Incoming call while unlocked: show the floating glassmorphic overlay heads-up window
            callOverlayManager.showOverlay()
            // Set silent/low priority for system notification so it doesn't collide
            callNotificationManager.setupNotification(lowPriority = true)
        } else {
            // Incoming (locked): high priority (FSI)
            // Incoming (unlocked): if user opted in, low priority -> manual activity start, otherwise high priority (FSI)
            val lowPriority = !isDeviceLocked && config.alwaysShowFullscreen

            callNotificationManager.setupNotification(lowPriority)
            if (
                lowPriority
                || !hasPermission(PERMISSION_POST_NOTIFICATIONS)
                || !canUseFullScreenIntent()
            ) {
                try {
                    startActivity(CallActivity.getStartIntent(this))
                } catch (_: Exception) {
                    callNotificationManager.setupNotification()
                }
            }
        }
    }

    override fun onCallRemoved(call: Call) {
        super.onCallRemoved(call)
        call.unregisterCallback(callListener)
        val wasPrimaryCall = call == CallManager.getPrimaryCall()
        CallManager.onCallRemoved(call)
        if (CallManager.getPhoneState() == NoCall) {
            CallManager.inCallService = null
            callNotificationManager.cancelNotification()
            callOverlayManager.hideOverlay()
        } else {
            callNotificationManager.setupNotification()
            if (wasPrimaryCall) {
                startActivity(CallActivity.getStartIntent(this))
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
        callOverlayManager.destroy()
    }
}
