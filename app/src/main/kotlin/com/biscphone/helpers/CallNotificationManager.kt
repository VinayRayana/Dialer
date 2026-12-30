package com.biscphone.helpers

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager.IMPORTANCE_DEFAULT
import android.app.NotificationManager.IMPORTANCE_HIGH
import android.app.PendingIntent
import android.app.Person
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.os.Build
import android.telecom.Call
import com.biscphone.commons.extensions.notificationManager
import com.biscphone.R
import com.biscphone.activities.CallActivity
import com.biscphone.receivers.CallActionReceiver

class CallNotificationManager(private val service: Service) {
    companion object {
        private const val CALL_NOTIFICATION_ID = 42
        private const val ACCEPT_CALL_CODE = 0
        private const val DECLINE_CALL_CODE = 1
    }

    private val context = service
    private val notificationManager = service.notificationManager
    private val callContactAvatarHelper = CallContactAvatarHelper(service)
    private var isForegroundActive = false

    /**
     * Returns true on Android 16+ (API 36+, including ColorOS 17) when the app is permitted
     * to post Promoted Ongoing Live Updates (ColorOS Live Alerts / Fluid Cloud).
     */
    fun isNativeLiveAlertsAvailable(): Boolean {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA &&
            try {
                notificationManager.canPostPromotedNotifications()
            } catch (_: Throwable) {
                false
            }
    }

    @SuppressLint("NewApi")
    fun setupNotification(lowPriority: Boolean = false) {
        val primaryCall = CallManager.getPrimaryCall() ?: return
        getCallContact(context.applicationContext, primaryCall) { callContact ->
            try {
                val currentPrimary = CallManager.getPrimaryCall() ?: return@getCallContact
                val callState = CallManager.getState() ?: return@getCallContact
                if (callState == Call.STATE_DISCONNECTED || callState == Call.STATE_DISCONNECTING) {
                    cancelNotification()
                    return@getCallContact
                }

                val callContactAvatar = callContactAvatarHelper.getCallContactAvatar(callContact)
                val circularAvatar = callContactAvatar?.let { callContactAvatarHelper.getCircularBitmap(it) }
                val isHighPriority = callState == Call.STATE_RINGING && !lowPriority
                val channelId = if (isHighPriority) "biscphone_call_high_priority" else "biscphone_call_ongoing"
                createNotificationChannel(isHighPriority, channelId)

                val openAppIntent = CallActivity.getStartIntent(context)
                val openAppPendingIntent = PendingIntent.getActivity(
                    context,
                    0,
                    openAppIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )

                val acceptCallIntent = Intent(context, CallActionReceiver::class.java).apply {
                    action = ACCEPT_CALL
                }
                val acceptPendingIntent = PendingIntent.getBroadcast(
                    context,
                    ACCEPT_CALL_CODE,
                    acceptCallIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )

                val declineCallIntent = Intent(context, CallActionReceiver::class.java).apply {
                    action = DECLINE_CALL
                }
                val declinePendingIntent = PendingIntent.getBroadcast(
                    context,
                    DECLINE_CALL_CODE,
                    declineCallIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )

                var callerName = callContact.name.ifEmpty { context.getString(R.string.unknown_caller) }
                if (callContact.numberLabel.isNotEmpty()) {
                    callerName += " • ${callContact.numberLabel}"
                }

                val contentTextId = when (callState) {
                    Call.STATE_RINGING -> R.string.is_calling
                    Call.STATE_DIALING, Call.STATE_CONNECTING -> R.string.dialing
                    Call.STATE_HOLDING -> R.string.call_on_hold
                    Call.STATE_DISCONNECTED -> R.string.call_ended
                    Call.STATE_DISCONNECTING -> R.string.call_ending
                    else -> R.string.ongoing_call
                }

                val notification = buildCallNotification(
                    channelId = channelId,
                    callerName = callerName,
                    statusText = context.getString(contentTextId),
                    callState = callState,
                    currentPrimary = currentPrimary,
                    circularAvatar = circularAvatar,
                    openAppPendingIntent = openAppPendingIntent,
                    acceptPendingIntent = acceptPendingIntent,
                    declinePendingIntent = declinePendingIntent,
                    isHighPriority = isHighPriority,
                    useCallStyle = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                )

                // Promote CallService to foregroundServiceType=phoneCall so Android 14-17 & ColorOS 17
                // accept Notification.CallStyle and promote it into native Live Alerts / Fluid Cloud!
                var postedViaForeground = false
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        service.startForeground(
                            CALL_NOTIFICATION_ID,
                            notification,
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL
                        )
                    } else {
                        service.startForeground(CALL_NOTIFICATION_ID, notification)
                    }
                    isForegroundActive = true
                    postedViaForeground = true
                } catch (_: Throwable) {
                    isForegroundActive = false
                }

                if (!postedViaForeground) {
                    // Fallback without CallStyle if foreground promotion was blocked on Android 14+
                    val fallbackNotification = buildCallNotification(
                        channelId = channelId,
                        callerName = callerName,
                        statusText = context.getString(contentTextId),
                        callState = callState,
                        currentPrimary = currentPrimary,
                        circularAvatar = circularAvatar,
                        openAppPendingIntent = openAppPendingIntent,
                        acceptPendingIntent = acceptPendingIntent,
                        declinePendingIntent = declinePendingIntent,
                        isHighPriority = isHighPriority,
                        useCallStyle = false
                    )
                    notificationManager.notify(CALL_NOTIFICATION_ID, fallbackNotification)
                }
            } catch (_: Throwable) {
                // Never allow a notification failure to crash CallService
            }
        }
    }

    @SuppressLint("NewApi")
    private fun buildCallNotification(
        channelId: String,
        callerName: String,
        statusText: String,
        callState: Int,
        currentPrimary: Call,
        circularAvatar: Bitmap?,
        openAppPendingIntent: PendingIntent,
        acceptPendingIntent: PendingIntent,
        declinePendingIntent: PendingIntent,
        isHighPriority: Boolean,
        useCallStyle: Boolean
    ): Notification {
        val builder = Notification.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_phone_vector)
            .setContentTitle(callerName)
            .setContentText(statusText)
            .setContentIntent(openAppPendingIntent)
            .setCategory(Notification.CATEGORY_CALL)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        }

        if (circularAvatar != null) {
            builder.setLargeIcon(circularAvatar)
        }

        val connectTime = currentPrimary.details?.connectTimeMillis ?: 0L
        if (callState == Call.STATE_ACTIVE) {
            val timerAnchor = if (connectTime > 0L) connectTime else System.currentTimeMillis()
            builder.setWhen(timerAnchor)
            builder.setUsesChronometer(true)
        } else {
            builder.setUsesChronometer(false)
        }

        if (useCallStyle && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val personBuilder = Person.Builder()
                .setName(callerName)
                .setImportant(true)
            if (circularAvatar != null) {
                personBuilder.setIcon(Icon.createWithBitmap(circularAvatar))
            }
            val callerPerson = personBuilder.build()

            val callStyle = if (callState == Call.STATE_RINGING) {
                Notification.CallStyle.forIncomingCall(callerPerson, declinePendingIntent, acceptPendingIntent)
            } else {
                Notification.CallStyle.forOngoingCall(callerPerson, declinePendingIntent)
            }
            builder.setStyle(callStyle)
        } else {
            if (callState == Call.STATE_RINGING) {
                builder.addAction(
                    Notification.Action.Builder(
                        Icon.createWithResource(context, R.drawable.ic_call_end),
                        context.getString(R.string.decline),
                        declinePendingIntent
                    ).build()
                )
                builder.addAction(
                    Notification.Action.Builder(
                        Icon.createWithResource(context, R.drawable.ic_phone_vector),
                        context.getString(R.string.accept),
                        acceptPendingIntent
                    ).build()
                )
            } else {
                builder.addAction(
                    Notification.Action.Builder(
                        Icon.createWithResource(context, R.drawable.ic_call_end),
                        context.getString(R.string.end_call),
                        declinePendingIntent
                    ).build()
                )
            }
        }

        // Android 16+ / ColorOS 17 Native Live Updates / Live Alerts promotion
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            builder.addExtras(
                android.os.Bundle().apply {
                    putBoolean("android.requestPromotedOngoing", true)
                }
            )
            when (callState) {
                Call.STATE_RINGING -> builder.setShortCriticalText(context.getString(R.string.is_calling))
                Call.STATE_DIALING, Call.STATE_CONNECTING -> builder.setShortCriticalText(context.getString(R.string.dialing))
                Call.STATE_HOLDING -> builder.setShortCriticalText(context.getString(R.string.call_on_hold))
                // For STATE_ACTIVE, omit shortCriticalText so the native chronometer ticks live inside the Live Alert pill
            }
        }

        if (isHighPriority) {
            builder.setFullScreenIntent(openAppPendingIntent, true)
        }

        return builder.build()
    }

    fun createNotificationChannel(isHighPriority: Boolean, channelId: String) {
        val name = if (isHighPriority) {
            context.getString(R.string.call_notification_channel_high_priority)
        } else {
            context.getString(R.string.call_notification_channel)
        }

        val importance = if (isHighPriority) IMPORTANCE_HIGH else IMPORTANCE_DEFAULT
        NotificationChannel(channelId, name, importance).apply {
            setSound(null, null)
            enableVibration(false)
            notificationManager.createNotificationChannel(this)
        }
    }

    fun cancelNotification() {
        try {
            if (isForegroundActive) {
                service.stopForeground(Service.STOP_FOREGROUND_REMOVE)
                isForegroundActive = false
            }
        } catch (_: Throwable) {
        }
        try {
            notificationManager.cancel(CALL_NOTIFICATION_ID)
        } catch (_: Throwable) {
        }
    }
}
