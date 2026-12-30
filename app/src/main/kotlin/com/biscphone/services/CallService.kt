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
    private lateinit var callNotificationManager: CallNotificationManager
    private lateinit var callOverlayManager: CallOverlayManager

    override fun onCreate() {
        super.onCreate()
        callNotificationManager = CallNotificationManager(this)
        callOverlayManager = CallOverlayManager(this)
    }

    private val callListener = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) {
            super.onStateChanged(call, state)
            if (state == Call.STATE_DISCONNECTED || state == Call.STATE_DISCONNECTING) {
                if (!CallManager.hasOtherLiveCalls(excluding = call)) {
                    callNotificationManager.cancelNotification()
                    callOverlayManager.hideOverlay()
                } else {
                    callNotificationManager.setupNotification(lowPriority = true)
                    callOverlayManager.updateOverlay()
                }
            } else {
                val isDeviceLocked = !powerManager.isInteractive || keyguardManager.isDeviceLocked
                val nativeLiveAlerts = callNotificationManager.isNativeLiveAlertsAvailable()
                val showIncomingOverlay = state == Call.STATE_RINGING &&
                    !nativeLiveAlerts &&
                    Settings.canDrawOverlays(this@CallService) &&
                    !CallActivity.isActivityVisible &&
                    !isDeviceLocked &&
                    !config.alwaysShowFullscreen
                callNotificationManager.setupNotification(lowPriority = showIncomingOverlay || state != Call.STATE_RINGING)
                if (showIncomingOverlay) {
                    callOverlayManager.showOverlay()
                } else if (!nativeLiveAlerts && !CallActivity.isActivityVisible && Settings.canDrawOverlays(this@CallService)) {
                    callOverlayManager.updateOverlay()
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
            } catch (_: Throwable) {
                callNotificationManager.setupNotification(lowPriority = false)
            }
        } else if (CallActivity.isActivityVisible) {
            // Call waiting: user is already on the caller screen; CallActivity will transition directly
            callOverlayManager.hideOverlay()
            callNotificationManager.setupNotification(lowPriority = true)
        } else if (callNotificationManager.isNativeLiveAlertsAvailable() && !isDeviceLocked && !config.alwaysShowFullscreen) {
            // ColorOS 17 / Android 16+ Native Live Alerts: post high-priority CallStyle Live Update
            // so the system renders the native incoming call capsule directly in the cutout!
            callOverlayManager.hideOverlay()
            callNotificationManager.setupNotification(lowPriority = false)
        } else if (hasOverlayPermission && !isDeviceLocked && !config.alwaysShowFullscreen) {
            // Fallback on older Android or if Live Alerts is disabled: show floating glass overlay banner
            callOverlayManager.showOverlay()
            callNotificationManager.setupNotification(lowPriority = true)
        } else {
            // Incoming (locked or fullscreen preference): high priority (FSI) or direct activity launch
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
                    callNotificationManager.setupNotification()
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
            callOverlayManager.hideOverlay()
        } else {
            callNotificationManager.setupNotification(lowPriority = true)
            callOverlayManager.updateOverlay()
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
        callOverlayManager.destroy()
    }
}
