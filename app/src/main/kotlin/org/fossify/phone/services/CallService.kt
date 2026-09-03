package org.fossify.phone.services

import android.provider.Settings
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.InCallService
import org.fossify.commons.extensions.canUseFullScreenIntent
import org.fossify.commons.extensions.hasPermission
import org.fossify.commons.helpers.PERMISSION_POST_NOTIFICATIONS
import org.fossify.phone.activities.CallActivity
import org.fossify.phone.extensions.config
import org.fossify.phone.extensions.isOutgoing
import org.fossify.phone.extensions.keyguardManager
import org.fossify.phone.extensions.powerManager
import org.fossify.phone.helpers.CallManager
import org.fossify.phone.helpers.CallNotificationManager
import org.fossify.phone.helpers.CallOverlayManager
import org.fossify.phone.helpers.NoCall
import org.fossify.phone.models.Events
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
                callNotificationManager.setupNotification()
                if (Settings.canDrawOverlays(this@CallService) && !CallActivity.isActivityVisible) {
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

        if (hasOverlayPermission && !isDeviceLocked && !config.alwaysShowFullscreen) {
            // Show the floating glassmorphic overlay heads-up window!
            callOverlayManager.showOverlay()
            // Set silent/low priority for system notification so it doesn't collide
            callNotificationManager.setupNotification(lowPriority = true)
        } else {
            // Incoming/Outgoing (locked): high priority (FSI)
            // Incoming (unlocked): if user opted in, low priority ➜ manual activity start, otherwise high priority (FSI)
            // Outgoing (unlocked): low priority ➜ manual activity start
            val lowPriority = when {
                isIncoming && isDeviceLocked -> false
                !isIncoming && isDeviceLocked -> false
                isIncoming && !isDeviceLocked -> config.alwaysShowFullscreen
                else -> true
            }

            callNotificationManager.setupNotification(lowPriority)
            if (
                lowPriority
                || !hasPermission(PERMISSION_POST_NOTIFICATIONS)
                || !canUseFullScreenIntent()
            ) {
                try {
                    startActivity(CallActivity.getStartIntent(this))
                } catch (_: Exception) {
                    // seems like startActivity can throw AndroidRuntimeException and
                    // ActivityNotFoundException, not yet sure when and why, lets show a notification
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
