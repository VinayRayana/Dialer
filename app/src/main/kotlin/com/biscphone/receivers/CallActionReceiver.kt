package com.biscphone.receivers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.biscphone.activities.CallActivity
import com.biscphone.helpers.ACCEPT_CALL
import com.biscphone.helpers.CallManager
import com.biscphone.helpers.DECLINE_CALL

class CallActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACCEPT_CALL -> {
                CallManager.accept()
                try {
                    context.startActivity(CallActivity.getStartIntent(context))
                } catch (_: Throwable) {
                }
            }

            DECLINE_CALL -> CallManager.reject()
        }
    }
}
