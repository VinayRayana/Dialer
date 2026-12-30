package com.biscphone.helpers

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager.IMPORTANCE_DEFAULT
import android.app.NotificationManager.IMPORTANCE_HIGH
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.telecom.Call
import com.biscphone.commons.extensions.notificationManager
import com.biscphone.R
import com.biscphone.activities.CallActivity
import com.biscphone.receivers.CallActionReceiver

class CallNotificationManager(private val context: Context) {
    companion object {
        private const val CALL_NOTIFICATION_ID = 42
        private const val ACCEPT_CALL_CODE = 0
        private const val DECLINE_CALL_CODE = 1
    }

    private val notificationManager = context.notificationManager
    private val callContactAvatarHelper = CallContactAvatarHelper(context)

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

                val builder = Notification.Builder(context, channelId)
                    .setSmallIcon(R.drawable.ic_phone_vector)
                    .setContentTitle(callerName)
                    .setContentText(context.getString(contentTextId))
                    .setContentIntent(openAppPendingIntent)
                    .setCategory(Notification.CATEGORY_CALL)
                    .setColor(context.getColor(R.color.pastel_mint))
                    .setOngoing(true)
                    .setOnlyAlertOnce(true)
                    .setShowWhen(true)
                    .setVisibility(Notification.VISIBILITY_PUBLIC)

                if (callContactAvatar != null) {
                    builder.setLargeIcon(callContactAvatarHelper.getCircularBitmap(callContactAvatar))
                }

                if (callState == Call.STATE_ACTIVE) {
                    val connectTime = currentPrimary.details?.connectTimeMillis ?: 0L
                    if (connectTime > 0L) {
                        builder.setWhen(connectTime)
                        builder.setUsesChronometer(true)
                    }
                } else {
                    builder.setUsesChronometer(false)
                }

                if (callState == Call.STATE_RINGING) {
                    val declineAction = Notification.Action.Builder(
                        Icon.createWithResource(context, R.drawable.ic_call_end),
                        context.getString(R.string.decline),
                        declinePendingIntent
                    ).build()
                    val acceptAction = Notification.Action.Builder(
                        Icon.createWithResource(context, R.drawable.ic_phone_vector),
                        context.getString(R.string.accept),
                        acceptPendingIntent
                    ).build()
                    builder.addAction(declineAction)
                    builder.addAction(acceptAction)
                } else {
                    val hangUpAction = Notification.Action.Builder(
                        Icon.createWithResource(context, R.drawable.ic_call_end),
                        context.getString(R.string.end_call),
                        declinePendingIntent
                    ).build()
                    builder.addAction(hangUpAction)
                }

                if (isHighPriority) {
                    builder.setFullScreenIntent(openAppPendingIntent, true)
                }

                notificationManager.notify(CALL_NOTIFICATION_ID, builder.build())
            } catch (_: Throwable) {
                // Never allow a notification failure to crash CallService
            }
        }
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
            notificationManager.cancel(CALL_NOTIFICATION_ID)
        } catch (_: Throwable) {
        }
    }
}
