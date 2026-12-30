package com.biscphone.helpers

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.InCallService
import android.telecom.VideoProfile
import com.biscphone.extensions.getStateCompat
import com.biscphone.extensions.hasCapability
import com.biscphone.extensions.isConference
import com.biscphone.models.AudioRoute
import java.util.concurrent.CopyOnWriteArraySet

// inspired by https://github.com/Chooloo/call_manage
class CallManager {
    companion object {
        @SuppressLint("StaticFieldLeak")
        var inCallService: InCallService? = null
        private var call: Call? = null
        private val calls = mutableListOf<Call>()
        private val callCallbacks = HashMap<Call, Call.Callback>()
        private val listeners = CopyOnWriteArraySet<CallManagerListener>()
        private val mainHandler = Handler(Looper.getMainLooper())

        fun onCallAdded(call: Call) {
            if (call !in calls) {
                calls.add(call)
            }
            val callback = object : Call.Callback() {
                override fun onStateChanged(call: Call, state: Int) {
                    updateState()
                }

                override fun onDetailsChanged(call: Call, details: Call.Details) {
                    updateState()
                }

                override fun onConferenceableCallsChanged(call: Call, conferenceableCalls: MutableList<Call>) {
                    updateState()
                }
            }
            callCallbacks[call] = callback
            call.registerCallback(callback)
            updateState()
        }

        fun onCallRemoved(call: Call) {
            callCallbacks.remove(call)?.let {
                try {
                    call.unregisterCallback(it)
                } catch (_: Exception) {
                }
            }
            calls.remove(call)
            updateState()
        }

        fun onAudioStateChanged(audioState: CallAudioState) {
            val route = AudioRoute.fromRoute(audioState.route) ?: return
            for (listener in listeners) {
                listener.onAudioStateChanged(route)
            }
        }

        private fun getLiveCalls(): List<Call> {
            return calls.filter { it.getStateCompat() != Call.STATE_DISCONNECTED }
        }

        fun getActiveCallCount(): Int = getLiveCalls().size

        fun hasOtherLiveCalls(excluding: Call? = null): Boolean {
            return getLiveCalls().any { it != excluding }
        }

        fun getPhoneState(): PhoneState {
            val liveCalls = getLiveCalls()
            return when (liveCalls.size) {
                0 -> NoCall
                1 -> SingleCall(liveCalls.first())
                2 -> {
                    val ringing = liveCalls.find { it.getStateCompat() == Call.STATE_RINGING }
                    val newCall = liveCalls.find {
                        val s = it.getStateCompat()
                        s == Call.STATE_CONNECTING || s == Call.STATE_DIALING || s == Call.STATE_SELECT_PHONE_ACCOUNT
                    }
                    val active = liveCalls.find { it.getStateCompat() == Call.STATE_ACTIVE }
                    val onHold = liveCalls.find { it.getStateCompat() == Call.STATE_HOLDING }

                    when {
                        // Prioritize incoming waiting call so user can immediately answer or decline it
                        ringing != null -> {
                            val other = liveCalls.first { it != ringing }
                            TwoCalls(ringing, other)
                        }
                        // Prioritize newly placed outgoing call (Add Call flow)
                        newCall != null -> {
                            val other = liveCalls.first { it != newCall }
                            TwoCalls(newCall, other)
                        }
                        active != null && onHold != null -> TwoCalls(active, onHold)
                        active != null -> {
                            val other = liveCalls.first { it != active }
                            TwoCalls(active, other)
                        }
                        else -> TwoCalls(liveCalls[0], liveCalls[1])
                    }
                }

                else -> {
                    val conference = liveCalls.find { it.isConference() }
                    if (conference == null) {
                        val ringing = liveCalls.find { it.getStateCompat() == Call.STATE_RINGING }
                        val active = liveCalls.find { it.getStateCompat() == Call.STATE_ACTIVE }
                        val primary = ringing ?: active ?: liveCalls.first()
                        val secondary = liveCalls.firstOrNull { it != primary }
                        return if (secondary != null) TwoCalls(primary, secondary) else SingleCall(primary)
                    }

                    val secondCall = if (conference.children.size + 1 != liveCalls.size) {
                        liveCalls.filter { !it.isConference() }
                            .subtract(conference.children.toSet())
                            .firstOrNull()
                    } else {
                        null
                    }
                    if (secondCall == null) {
                        SingleCall(conference)
                    } else {
                        val newCallState = secondCall.getStateCompat()
                        if (
                            newCallState == Call.STATE_RINGING ||
                            newCallState == Call.STATE_ACTIVE ||
                            newCallState == Call.STATE_CONNECTING ||
                            newCallState == Call.STATE_DIALING ||
                            newCallState == Call.STATE_SELECT_PHONE_ACCOUNT
                        ) {
                            TwoCalls(secondCall, conference)
                        } else {
                            TwoCalls(conference, secondCall)
                        }
                    }
                }
            }
        }

        private fun getCallAudioState() = inCallService?.callAudioState

        fun getSupportedAudioRoutes(): Array<AudioRoute> {
            return AudioRoute.values().filter {
                val supportedRouteMask = getCallAudioState()?.supportedRouteMask
                if (supportedRouteMask != null) {
                    supportedRouteMask and it.route == it.route
                } else {
                    false
                }
            }.toTypedArray()
        }

        fun getCallAudioRoute() = AudioRoute.fromRoute(getCallAudioState()?.route)

        fun setAudioRoute(newRoute: Int) {
            inCallService?.setAudioRoute(newRoute)
        }

        private fun updateState() {
            // Remove disconnected calls first so PhoneState always reflects live calls
            calls.removeAll { it.getStateCompat() == Call.STATE_DISCONNECTED }

            val primaryCall = when (val phoneState = getPhoneState()) {
                is NoCall -> null
                is SingleCall -> phoneState.call
                is TwoCalls -> phoneState.active
            }

            val primaryChanged = primaryCall != call
            call = primaryCall

            if (primaryChanged && primaryCall != null) {
                for (listener in listeners) {
                    listener.onPrimaryCallChanged(primaryCall)
                }
            }
            // Always notify state changes so multi-call banners, hold states, and capabilities stay synced
            for (listener in listeners) {
                listener.onStateChanged()
            }
        }

        fun getPrimaryCall(): Call? {
            return call ?: getLiveCalls().firstOrNull()
        }

        fun getRingingCall(): Call? {
            return getLiveCalls().find { it.getStateCompat() == Call.STATE_RINGING }
        }

        fun getConferenceCalls(): List<Call> {
            return getLiveCalls().find { it.isConference() }?.children ?: emptyList()
        }

        fun accept() {
            val targetCall = getRingingCall() ?: getPrimaryCall() ?: return
            targetCall.answer(VideoProfile.STATE_AUDIO_ONLY)
        }

        fun reject() {
            val targetCall = getRingingCall() ?: getPrimaryCall() ?: return
            val state = targetCall.getStateCompat()
            if (state == Call.STATE_RINGING) {
                targetCall.reject(false, null)
            } else if (state != Call.STATE_DISCONNECTED && state != Call.STATE_DISCONNECTING) {
                targetCall.disconnect()
            }
        }

        fun canHold(target: Call? = getPrimaryCall()): Boolean {
            if (target == null) return false
            val state = target.getStateCompat()
            return state == Call.STATE_HOLDING ||
                (state == Call.STATE_ACTIVE && (
                    target.hasCapability(Call.Details.CAPABILITY_HOLD) ||
                        target.hasCapability(Call.Details.CAPABILITY_SUPPORT_HOLD)
                    ))
        }

        fun toggleHold(): Boolean {
            val targetCall = getPrimaryCall() ?: return false
            val isOnHold = targetCall.getStateCompat() == Call.STATE_HOLDING
            if (isOnHold) {
                targetCall.unhold()
                return false
            } else {
                targetCall.hold()
                return true
            }
        }

        fun canSwap(): Boolean {
            val liveCalls = getLiveCalls()
            if (liveCalls.size > 1) {
                return liveCalls.any { it.getStateCompat() == Call.STATE_HOLDING } ||
                    liveCalls.any { it.hasCapability(Call.Details.CAPABILITY_SWAP_CONFERENCE) }
            }
            return getPrimaryCall()?.hasCapability(Call.Details.CAPABILITY_SWAP_CONFERENCE) == true
        }

        fun swap() {
            val liveCalls = getLiveCalls()
            val heldCall = liveCalls.find { it.getStateCompat() == Call.STATE_HOLDING }
            if (heldCall != null) {
                heldCall.unhold()
                return
            }

            val swappable = liveCalls.find { it.hasCapability(Call.Details.CAPABILITY_SWAP_CONFERENCE) }
            if (swappable != null) {
                swappable.swapConference()
                return
            }

            // Fallback: if two calls exist and primary is active, hold primary so Telecom promotes the other
            val primary = getPrimaryCall()
            if (liveCalls.size > 1 && primary != null && primary.getStateCompat() == Call.STATE_ACTIVE) {
                primary.hold()
            }
        }

        fun canMerge(): Boolean {
            val liveCalls = getLiveCalls()
            if (liveCalls.size < 2) {
                return getPrimaryCall()?.hasCapability(Call.Details.CAPABILITY_MERGE_CONFERENCE) == true
            }
            return liveCalls.any {
                it.conferenceableCalls.isNotEmpty() || it.hasCapability(Call.Details.CAPABILITY_MERGE_CONFERENCE)
            }
        }

        fun merge() {
            val primary = getPrimaryCall() ?: return
            val conferenceableCalls = primary.conferenceableCalls
            if (conferenceableCalls.isNotEmpty()) {
                primary.conference(conferenceableCalls.first())
                return
            }

            val otherWithConferenceable = getLiveCalls().firstOrNull { it != primary && it.conferenceableCalls.isNotEmpty() }
            if (otherWithConferenceable != null) {
                otherWithConferenceable.conference(otherWithConferenceable.conferenceableCalls.first())
                return
            }

            val mergeable = getLiveCalls().firstOrNull { it.hasCapability(Call.Details.CAPABILITY_MERGE_CONFERENCE) }
            mergeable?.mergeConference()
        }

        fun addListener(listener: CallManagerListener) {
            listeners.add(listener)
        }

        fun removeListener(listener: CallManagerListener) {
            listeners.remove(listener)
        }

        fun getState() = getPrimaryCall()?.getStateCompat()

        fun keypad(char: Char) {
            val target = getPrimaryCall() ?: return
            target.playDtmfTone(char)
            mainHandler.postDelayed({
                target.stopDtmfTone()
            }, DIALPAD_TONE_LENGTH_MS)
        }
    }
}

interface CallManagerListener {
    fun onStateChanged()
    fun onAudioStateChanged(audioState: AudioRoute)
    fun onPrimaryCallChanged(call: Call)
}

sealed class PhoneState
object NoCall : PhoneState()
class SingleCall(val call: Call) : PhoneState()
class TwoCalls(val active: Call, val onHold: Call) : PhoneState()
