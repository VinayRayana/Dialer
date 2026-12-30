package com.biscphone.activities

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.telecom.Call
import android.telecom.CallAudioState
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.ImageView
import androidx.core.os.postDelayed
import androidx.core.view.children
import androidx.core.view.setPadding
import androidx.core.view.updatePadding
import com.bumptech.glide.Glide
import com.bumptech.glide.request.RequestOptions
import com.biscphone.commons.extensions.*
import com.biscphone.commons.helpers.*
import com.biscphone.commons.models.SimpleListItem
import com.biscphone.R
import com.biscphone.databinding.ActivityCallBinding
import com.biscphone.dialogs.DynamicBottomSheetChooserDialog
import com.biscphone.extensions.*
import com.biscphone.helpers.*
import com.biscphone.models.AudioRoute
import com.biscphone.models.CallContact
import kotlin.math.abs

class CallActivity : SimpleActivity() {
    companion object {
        var isActivityVisible = false

        fun getStartIntent(context: Context): Intent {
            val openAppIntent = Intent(context, CallActivity::class.java)
            openAppIntent.flags = Intent.FLAG_ACTIVITY_BROUGHT_TO_FRONT or Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
            return openAppIntent
        }
    }

    private val binding by viewBinding(ActivityCallBinding::inflate)

    private var isSpeakerOn = false
    private var isMicrophoneOff = false
    private var isCallEnded = false
    private var callContact: CallContact? = null
    private var proximityWakeLock: PowerManager.WakeLock? = null
    private var screenOnWakeLock: PowerManager.WakeLock? = null
    private var callDuration = 0
    private val callDurationHandler = Handler(Looper.getMainLooper())
    private var statusPulseAnimator: ObjectAnimator? = null
    private var viewsUnderDialpad = arrayListOf<Pair<View, Float>>()
    private var dialpadHeight = 0f

    private var audioRouteChooserDialog: DynamicBottomSheetChooserDialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(binding.root)

        if (CallManager.getPhoneState() == NoCall) {
            finish()
            return
        }

        setupEdgeToEdge(
            padTopSystem = listOf(binding.callHolder),
            padBottomSystem = listOf(binding.callHolder),
        )

        binding.callHolder.setBackgroundResource(
            if (config.isToastedBiscuitThemeActive) R.drawable.bg_call_screen_ambient_toasted
            else R.drawable.bg_call_screen_ambient
        )
        updateTextColors(binding.callHolder)
        if (config.isToastedBiscuitThemeActive) {
            binding.callStatusLabel.background = com.biscphone.helpers.BiscuitEasterEgg.createSoftPillDrawable(
                primaryColor = getProperPrimaryColor(),
                cornerRadiusPx = 14f * resources.displayMetrics.density
            )
            binding.callStatusLabel.setTextColor(getProperPrimaryColor())
        }

        initButtons()
        audioManager.mode = AudioManager.MODE_IN_CALL
        addLockScreenFlags()
        CallManager.addListener(callCallback)
        updateCallContactInfo(CallManager.getPrimaryCall())
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        isCallEnded = false
        updateCallContactInfo(CallManager.getPrimaryCall())
        updateState()
    }

    override fun onResume() {
        super.onResume()
        isActivityVisible = true
        updateState()
    }

    override fun onPause() {
        super.onPause()
        isActivityVisible = false
    }

    override fun onDestroy() {
        super.onDestroy()
        CallManager.removeListener(callCallback)
        callDurationHandler.removeCallbacks(updateCallDurationTask)
        stopRingingAtmosphere()
        binding.incomingCallSlider.stopAnimations()
        disableProximitySensor()

        if (screenOnWakeLock?.isHeld == true) {
            screenOnWakeLock!!.release()
        }
    }

    override fun onBackPressedCompat(): Boolean {
        if (binding.dialpadWrapper.isVisible()) {
            hideDialpad()
            return true
        }

        val callState = CallManager.getState()
        if (callState == Call.STATE_CONNECTING || callState == Call.STATE_DIALING) {
            toast(R.string.call_is_being_connected)
            // Allow user to go back but show toast - they can return to call via notification
            return false
        }

        // Allow minimizing active call - user can return via notification
        return false
    }

    private fun initButtons() = binding.apply {
        val acceptColor = getProperPrimaryColor()
        val declineColor = getColor(R.color.pastel_coral)

        ringingHalo.setHaloColor(acceptColor)
        incomingDragGlow.setColors(accept = acceptColor, decline = declineColor)

        if (config.disableSwipeToAnswer) {
            incomingSliderContainer.beGone()
            incomingTapButtonsHolder.beVisible()

            callAccept.background = BiscuitEasterEgg.createAccentGradientDrawable(
                primaryColor = acceptColor,
                isOval = true
            )
            callAccept.applyColorFilter(acceptColor.getContrastColor())

            callDecline.setOnClickListener {
                animateControlTap(it)
                endCall()
            }

            callAccept.setOnClickListener {
                animateControlTap(it)
                acceptCall()
            }
        } else {
            incomingTapButtonsHolder.beGone()
            incomingSliderContainer.beVisible()
            setupIncomingSlider(acceptColor, declineColor)
        }

        callToggleMicrophone.setOnClickListener {
            animateControlTap(it)
            toggleMicrophone()
        }

        callToggleSpeaker.setOnClickListener {
            animateControlTap(it)
            changeCallAudioRoute()
        }

        callDialpad.setOnClickListener {
            animateControlTap(it)
            toggleDialpadVisibility()
        }

        dialpadClose.setOnClickListener {
            hideDialpad()
        }

        callToggleHold.setOnClickListener {
            animateControlTap(it)
            toggleHold()
        }

        callAdd.setOnClickListener {
            animateControlTap(it)
            Intent(applicationContext, DialpadActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NO_HISTORY)
                putExtra(DialpadActivity.EXTRA_IS_ADD_CALL, true)
                startActivity(this)
            }
        }

        callSwap.setOnClickListener {
            animateControlTap(it)
            CallManager.swap()
        }

        callMerge.setOnClickListener {
            animateControlTap(it)
            CallManager.merge()
        }

        onHoldStatusHolder.setOnClickListener {
            if (CallManager.canSwap()) {
                CallManager.swap()
            }
        }

        callManage.setOnClickListener {
            startActivity(Intent(this@CallActivity, ConferenceActivity::class.java))
        }

        callEnd.setOnClickListener {
            animateControlTap(it)
            endCall()
        }

        dialpadInclude.apply {
            dialpad0Holder.setOnClickListener { dialpadPressed('0') }
            dialpad1Holder.setOnClickListener { dialpadPressed('1') }
            dialpad2Holder.setOnClickListener { dialpadPressed('2') }
            dialpad3Holder.setOnClickListener { dialpadPressed('3') }
            dialpad4Holder.setOnClickListener { dialpadPressed('4') }
            dialpad5Holder.setOnClickListener { dialpadPressed('5') }
            dialpad6Holder.setOnClickListener { dialpadPressed('6') }
            dialpad7Holder.setOnClickListener { dialpadPressed('7') }
            dialpad8Holder.setOnClickListener { dialpadPressed('8') }
            dialpad9Holder.setOnClickListener { dialpadPressed('9') }

            dialpad0Holder.setOnLongClickListener { dialpadPressed('+'); true }
            dialpadAsteriskHolder.setOnClickListener { dialpadPressed('*') }
            dialpadHashtagHolder.setOnClickListener { dialpadPressed('#') }
            dialpadClearChar.setOnClickListener { clearChar(it) }
            dialpadClearChar.setOnLongClickListener { clearInput() }
        }

        arrayOf(dialpadClose, dialpadClearChar).forEach {
            it.applyColorFilter(getProperTextColor())
        }

        val bgColor = getProperBackgroundColor()
        arrayOf(
            callToggleMicrophone, callToggleSpeaker, callDialpad,
            callToggleHold, callAdd, callSwap, callMerge, callManage
        ).forEach {
            it.setBackgroundResource(R.drawable.bg_call_control_glass)
            it.applyColorFilter(bgColor.getContrastColor())
        }

        arrayOf(
            callToggleMicrophone, callToggleSpeaker, callDialpad,
            callToggleHold, callAdd, callSwap, callMerge, callManage
        ).forEach { imageView ->
            imageView.setOnLongClickListener {
                if (!imageView.contentDescription.isNullOrEmpty()) {
                    toast(imageView.contentDescription.toString())
                }
                true
            }
        }

        dialpadInput.disableKeyboard()

        dialpadWrapper.onGlobalLayout {
            dialpadHeight = dialpadWrapper.height.toFloat()
        }
    }

    private fun setupIncomingSlider(acceptColor: Int, declineColor: Int) = binding.apply {
        incomingCallSlider.setThemeColors(accept = acceptColor, decline = declineColor)
        callSliderDeclineLabel.setTextColor(declineColor)
        callSliderAcceptLabel.setTextColor(acceptColor)

        incomingCallSlider.onAccept = {
            acceptCall()
        }
        incomingCallSlider.onDecline = {
            endCall()
        }
        incomingCallSlider.onDragProgressChanged = { progress ->
            incomingDragGlow.setDragProgress(progress)
            val absP = abs(progress)
            val declineAlpha = when {
                progress < 0f -> (0.72f + absP * 0.28f).coerceAtMost(1f)
                progress > 0f -> (0.72f - absP * 0.52f).coerceAtLeast(0.18f)
                else -> 0.72f
            }
            val acceptAlpha = when {
                progress > 0f -> (0.72f + absP * 0.28f).coerceAtMost(1f)
                progress < 0f -> (0.72f - absP * 0.52f).coerceAtLeast(0.18f)
                else -> 0.72f
            }
            callSliderDeclineLabel.alpha = declineAlpha
            callSliderAcceptLabel.alpha = acceptAlpha
        }
    }

    private fun dialpadPressed(char: Char) {
        CallManager.keypad(char)
        binding.dialpadInput.addCharacter(char)
    }

    private fun changeCallAudioRoute() {
        val supportAudioRoutes = CallManager.getSupportedAudioRoutes()
        if (supportAudioRoutes.contains(AudioRoute.BLUETOOTH)) {
            createOrUpdateAudioRouteChooser(supportAudioRoutes)
        } else {
            val isSpeakerOn = !isSpeakerOn
            val newRoute = if (isSpeakerOn) CallAudioState.ROUTE_SPEAKER else CallAudioState.ROUTE_WIRED_OR_EARPIECE
            CallManager.setAudioRoute(newRoute)
        }
    }

    private fun createOrUpdateAudioRouteChooser(routes: Array<AudioRoute>, create: Boolean = true) {
        val callAudioRoute = CallManager.getCallAudioRoute()
        val items = routes
            .sortedByDescending { it.route }
            .map {
                SimpleListItem(id = it.route, textRes = it.stringRes, imageRes = it.iconRes, selected = it == callAudioRoute)
            }
            .toTypedArray()

        if (audioRouteChooserDialog?.isVisible == true) {
            audioRouteChooserDialog?.updateChooserItems(items)
        } else if (create) {
            audioRouteChooserDialog = DynamicBottomSheetChooserDialog.createChooser(
                fragmentManager = supportFragmentManager,
                title = R.string.choose_audio_route,
                items = items
            ) {
                audioRouteChooserDialog = null
                CallManager.setAudioRoute(it.id)
            }
        }
    }

    private fun updateCallAudioState(route: AudioRoute?) {
        if (route != null) {
            isMicrophoneOff = audioManager.isMicrophoneMute
            updateMicrophoneButton()

            isSpeakerOn = route == AudioRoute.SPEAKER
            val supportedAudioRoutes = CallManager.getSupportedAudioRoutes()
            binding.callToggleSpeaker.apply {
                val bluetoothConnected = supportedAudioRoutes.contains(AudioRoute.BLUETOOTH)
                contentDescription = if (bluetoothConnected) {
                    getString(R.string.choose_audio_route)
                } else {
                    getString(if (isSpeakerOn) R.string.turn_speaker_off else R.string.turn_speaker_on)
                }
                // show speaker icon when a headset is connected, a headset icon maybe confusing to some
                if (route == AudioRoute.WIRED_HEADSET) {
                    setImageResource(R.drawable.ic_volume_down_vector)
                } else {
                    setImageResource(route.iconRes)
                }
            }
            toggleButtonColor(binding.callToggleSpeaker, enabled = route != AudioRoute.EARPIECE && route != AudioRoute.WIRED_HEADSET)
            createOrUpdateAudioRouteChooser(supportedAudioRoutes, create = false)

            if (isSpeakerOn) {
                disableProximitySensor()
            } else {
                enableProximitySensor()
            }
        }
    }

    private fun toggleMicrophone() {
        isMicrophoneOff = !isMicrophoneOff
        audioManager.isMicrophoneMute = isMicrophoneOff
        CallManager.inCallService?.setMuted(isMicrophoneOff)
        updateMicrophoneButton()
    }

    private fun updateMicrophoneButton() {
        toggleButtonColor(binding.callToggleMicrophone, isMicrophoneOff)
        binding.callToggleMicrophone.contentDescription = getString(if (isMicrophoneOff) R.string.turn_microphone_on else R.string.turn_microphone_off)
    }

    private fun toggleDialpadVisibility() {
        if (binding.dialpadWrapper.isVisible()) hideDialpad() else showDialpad()
    }

    private fun findVisibleViewsUnderDialpad(): Sequence<Pair<View, Float>> {
        return binding.ongoingCallHolder.children
            .filter { it is ImageView && it.isVisible() }
            .map { view -> Pair(view, view.alpha) }
    }

    private fun showDialpad() {
        binding.dialpadWrapper.apply {
            updatePadding(
                bottom = binding.root.bottom - binding.callEnd.top + resources.getDimensionPixelSize(R.dimen.activity_margin)
            )

            translationY = dialpadHeight
            alpha = 0f
            animate()
                .withStartAction { beVisible() }
                .setInterpolator(AccelerateDecelerateInterpolator())
                .setDuration(200L)
                .alpha(1f)
                .translationY(0f)
                .start()
        }

        viewsUnderDialpad.clear()
        viewsUnderDialpad.addAll(findVisibleViewsUnderDialpad())
        viewsUnderDialpad.forEach { (view, _) ->
            view.run {
                animate().scaleX(0f).alpha(0f).withEndAction { beGone() }.duration = 250L
                animate().scaleY(0f).alpha(0f).withEndAction { beGone() }.duration = 250L
            }
        }
    }

    private fun hideDialpad() {
        binding.dialpadWrapper.animate()
            .withEndAction { binding.dialpadWrapper.beGone() }
            .setInterpolator(AccelerateDecelerateInterpolator())
            .setDuration(200L)
            .alpha(0f)
            .translationY(dialpadHeight)
            .start()

        viewsUnderDialpad.forEach { (view, alpha) ->
            view.run {
                animate().withStartAction { beVisible() }.setInterpolator(OvershootInterpolator()).scaleX(1f).alpha(alpha).duration = 250L
                animate().withStartAction { beVisible() }.setInterpolator(OvershootInterpolator()).scaleY(1f).alpha(alpha).duration = 250L
            }
        }
    }

    private fun toggleHold() {
        val primary = CallManager.getPrimaryCall() ?: return
        val currentlyOnHold = primary.getStateCompat() == Call.STATE_HOLDING
        if (!currentlyOnHold && !CallManager.canHold(primary)) {
            // Still attempt hold in case carrier omits capability bit, but inform if unchanged
            CallManager.toggleHold()
            return
        }
        val expectedOnHold = CallManager.toggleHold()
        syncHoldUI(expectedOnHold)
    }

    private fun syncHoldUI(isOnHold: Boolean) {
        toggleButtonColor(binding.callToggleHold, isOnHold)
        binding.callToggleHold.contentDescription = getString(if (isOnHold) R.string.resume_call else R.string.hold_call)
        binding.holdStatusLabel.beInvisibleIf(!isOnHold)
    }

    private fun animateControlTap(view: View) {
        view.animate().cancel()
        view.animate()
            .scaleX(0.90f)
            .scaleY(0.90f)
            .setDuration(75L)
            .withEndAction {
                view.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(140L)
                    .setInterpolator(OvershootInterpolator(1.6f))
                    .start()
            }
            .start()
    }

    private fun updateOtherPersonsInfo(avatarUri: String?) {
        if (callContact == null) {
            return
        }

        binding.apply {
            val (name, _, number, numberLabel) = callContact!!
            val resolvedName = name.ifEmpty { getString(R.string.unknown_caller) }
            if (callerNameLabel.text.toString() != resolvedName) {
                callerNameLabel.alpha = 0f
                callerNameLabel.text = resolvedName
                callerNameLabel.animate().alpha(1f).setDuration(160L).start()
            }
            if (number.isNotEmpty() && number != name) {
                callerNumber.beVisible()
                callerNumber.text = if (numberLabel.isNotEmpty()) "$number - $numberLabel" else number
            } else {
                callerNumber.beGone()
            }

            callerAvatar.apply {
                if (avatarUri.isNullOrEmpty()) {
                    val bgColor = getProperPrimaryColor()
                    setBackgroundResource(R.drawable.circle_background)
                    setImageResource(R.drawable.ic_person_vector)
                    setPadding(resources.getDimensionPixelSize(R.dimen.activity_margin))
                    applyColorFilter(bgColor.getContrastColor())
                    background.applyColorFilter(bgColor)
                } else {
                    if (!isFinishing && !isDestroyed) {
                        clearColorFilter()
                        background = null
                        setPadding(0)
                        Glide.with(this)
                            .load(avatarUri)
                            .apply(RequestOptions.circleCropTransform())
                            .into(this)
                    }
                }
            }
        }
    }

    private fun getContactNameOrNumber(contact: CallContact): String {
        return contact.name.ifEmpty {
            contact.number.ifEmpty {
                getString(R.string.unknown_caller)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun checkCalledSIMCard() {
        try {
            val simLabels = getAvailableSIMCardLabels()
            if (simLabels.size > 1) {
                val activeHandle = CallManager.getPrimaryCall()?.details?.accountHandle
                var matched = false
                simLabels.forEachIndexed { index, sim ->
                    if (sim.handle == activeHandle) {
                        matched = true
                        binding.apply {
                            callSimPill.text = "SIM ${sim.id}"
                            callSimPill.beVisible()
                            when (sim.id) {
                                1 -> {
                                    val primary = getProperPrimaryColor()
                                    callSimPill.background = BiscuitEasterEgg.createSoftPillDrawable(
                                        primaryColor = primary,
                                        cornerRadiusPx = 12f * resources.displayMetrics.density
                                    )
                                    callSimPill.setTextColor(primary)
                                }
                                2 -> {
                                    callSimPill.setBackgroundResource(R.drawable.bg_pill_badge_sim2)
                                    callSimPill.setTextColor(getColor(R.color.sim_2_pill_text))
                                }
                                else -> {
                                    callSimPill.setBackgroundResource(R.drawable.bg_pill_badge_neutral)
                                    callSimPill.setTextColor(getColor(R.color.sim_neutral_pill_text))
                                }
                            }
                        }

                        val acceptDrawableId = when (index) {
                            0 -> R.drawable.ic_phone_one_vector
                            1 -> R.drawable.ic_phone_two_vector
                            else -> R.drawable.ic_call_accept
                        }

                        binding.callAccept.setImageResource(acceptDrawableId)
                        binding.incomingCallSlider.setAcceptIconRes(acceptDrawableId)
                    }
                }
                if (!matched) {
                    binding.callSimPill.beGone()
                }
            } else {
                binding.callSimPill.beGone()
            }
        } catch (ignored: Exception) {
        }
    }

    private fun updateCallState(call: Call) {
        val state = call.getStateCompat()
        val isCallWaiting = (CallManager.getPhoneState() is TwoCalls) && (state == Call.STATE_RINGING)

        when (state) {
            Call.STATE_RINGING -> callRinging(isCallWaiting)
            Call.STATE_ACTIVE -> callStarted()
            Call.STATE_HOLDING -> callHeld()
            Call.STATE_DISCONNECTED -> {
                if (!CallManager.hasOtherLiveCalls(excluding = call)) {
                    endCall()
                }
            }
            Call.STATE_CONNECTING, Call.STATE_DIALING -> initOutgoingCallUI()
            Call.STATE_SELECT_PHONE_ACCOUNT -> showPhoneAccountPicker()
        }

        val statusTextId = when (state) {
            Call.STATE_RINGING -> if (isCallWaiting) R.string.call_waiting else R.string.incoming_call
            Call.STATE_CONNECTING, Call.STATE_DIALING -> R.string.dialing
            Call.STATE_HOLDING -> R.string.call_on_hold
            else -> 0
        }

        binding.apply {
            if (statusTextId != 0) {
                callStatusLabel.text = getString(statusTextId)
            }

            syncHoldUI(state == Call.STATE_HOLDING)
            callManage.beVisibleIf(!isCallEnded && call.hasCapability(Call.Details.CAPABILITY_MANAGE_CONFERENCE))
            setActionButtonEnabled(callSwap, enabled = !isCallEnded && CallManager.canSwap())
            setActionButtonEnabled(callMerge, enabled = !isCallEnded && CallManager.canMerge())
        }
    }

    private fun updateState() {
        val phoneState = CallManager.getPhoneState()
        if (phoneState is NoCall) {
            if (!isCallEnded) {
                endCall()
            }
            return
        }

        isCallEnded = false
        if (phoneState is SingleCall) {
            updateCallState(phoneState.call)
            updateCallOnHoldState(null)
            val state = phoneState.call.getStateCompat()
            val canHoldOrResume = !isCallEnded && (state == Call.STATE_ACTIVE || state == Call.STATE_HOLDING)
            val canAddCall = !isCallEnded && (state == Call.STATE_ACTIVE || state == Call.STATE_HOLDING)
            setActionButtonEnabled(binding.callToggleHold, canHoldOrResume)
            setActionButtonEnabled(binding.callAdd, canAddCall)
        } else if (phoneState is TwoCalls) {
            updateCallState(phoneState.active)
            updateCallOnHoldState(phoneState.onHold)
        }

        updateCallAudioState(CallManager.getCallAudioRoute())
    }

    private fun updateCallOnHoldState(call: Call?) {
        val hasCallOnHold = call != null
        if (hasCallOnHold) {
            val secondaryState = call!!.getStateCompat()
            binding.onHoldLabel.text = getString(
                when (secondaryState) {
                    Call.STATE_HOLDING -> R.string.call_on_hold
                    Call.STATE_ACTIVE -> R.string.active_call
                    else -> R.string.ongoing_call
                }
            )
            getCallContact(applicationContext, call) { contact ->
                runOnUiThread {
                    binding.onHoldCallerName.text = getContactNameOrNumber(contact)
                }
            }
        }
        binding.apply {
            onHoldStatusHolder.beVisibleIf(hasCallOnHold)
            controlsSingleCall.beVisibleIf(!hasCallOnHold)
            controlsTwoCalls.beVisibleIf(hasCallOnHold)
        }
    }

    private fun updateCallContactInfo(call: Call?) {
        getCallContact(applicationContext, call) { contact ->
            if (call != CallManager.getPrimaryCall()) {
                return@getCallContact
            }
            callContact = contact
            val avatar = if (!call.isConference()) contact.photoUri else null
            runOnUiThread {
                updateOtherPersonsInfo(avatar)
                checkCalledSIMCard()
            }
        }
    }

    private fun acceptCall() {
        CallManager.accept()
    }

    private fun startRingingAtmosphere() = binding.apply {
        ringingHalo.animate().cancel()
        ringingHalo.alpha = 1f
        ringingHalo.startPulsing()

        incomingDragGlow.animate().cancel()
        incomingDragGlow.alpha = 1f
        incomingDragGlow.beVisible()

        if (statusPulseAnimator?.isRunning != true) {
            statusPulseAnimator = ObjectAnimator.ofFloat(callStatusLabel, View.ALPHA, 1f, 0.56f, 1f).apply {
                duration = 1700L
                repeatCount = ValueAnimator.INFINITE
                interpolator = AccelerateDecelerateInterpolator()
                start()
            }
        }
    }

    private fun stopRingingAtmosphere() = binding.apply {
        statusPulseAnimator?.cancel()
        statusPulseAnimator = null
        callStatusLabel.alpha = 1f

        if (ringingHalo.isVisible()) {
            ringingHalo.animate().cancel()
            ringingHalo.animate()
                .alpha(0f)
                .setDuration(220L)
                .withEndAction {
                    ringingHalo.stopPulsing()
                    ringingHalo.beGone()
                }
                .start()
        } else {
            ringingHalo.stopPulsing()
        }

        if (incomingDragGlow.isVisible()) {
            incomingDragGlow.animate().cancel()
            incomingDragGlow.animate()
                .alpha(0f)
                .setDuration(220L)
                .withEndAction {
                    incomingDragGlow.setDragProgress(0f)
                    incomingDragGlow.beGone()
                }
                .start()
        }
    }

    private fun animateOutIncomingUI() = binding.apply {
        if (incomingCallHolder.isVisible()) {
            incomingCallHolder.animate().cancel()
            incomingCallHolder.animate()
                .alpha(0f)
                .translationY(32f * resources.displayMetrics.density)
                .scaleX(0.94f)
                .scaleY(0.94f)
                .setDuration(200L)
                .setInterpolator(DecelerateInterpolator())
                .withEndAction {
                    incomingCallHolder.beGone()
                    incomingCallHolder.alpha = 1f
                    incomingCallHolder.translationY = 0f
                    incomingCallHolder.scaleX = 1f
                    incomingCallHolder.scaleY = 1f
                    incomingCallSlider.reset()
                }
                .start()
        }
    }

    private fun animateInOngoingUI() = binding.apply {
        ongoingCallHolder.animate().cancel()
        if (!ongoingCallHolder.isVisible() || ongoingCallHolder.alpha < 0.99f) {
            if (!ongoingCallHolder.isVisible()) {
                ongoingCallHolder.alpha = 0f
                ongoingCallHolder.translationY = 28f * resources.displayMetrics.density
                ongoingCallHolder.scaleX = 0.95f
                ongoingCallHolder.scaleY = 0.95f
                ongoingCallHolder.beVisible()
            }
            ongoingCallHolder.animate()
                .alpha(1f)
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(260L)
                .setInterpolator(DecelerateInterpolator(1.6f))
                .start()
        }
        callEnd.animate().cancel()
        if (!callEnd.isVisible() || callEnd.alpha < 0.99f) {
            if (!callEnd.isVisible()) {
                callEnd.alpha = 0f
                callEnd.scaleX = 0.78f
                callEnd.scaleY = 0.78f
                callEnd.beVisible()
            }
            callEnd.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(260L)
                .setInterpolator(OvershootInterpolator(1.4f))
                .start()
        }
    }

    private fun initOutgoingCallUI() {
        enableProximitySensor()
        stopRingingAtmosphere()
        animateOutIncomingUI()
        animateInOngoingUI()
    }

    private fun callRinging(isCallWaiting: Boolean) {
        if (binding.dialpadWrapper.isVisible()) {
            hideDialpad()
        }

        val acceptText = getString(if (isCallWaiting) R.string.hold_and_accept else R.string.accept)
        binding.callSliderAcceptLabel.text = acceptText
        binding.callAcceptLabel.text = acceptText

        if (binding.ongoingCallHolder.isVisible()) {
            binding.ongoingCallHolder.animate().cancel()
            binding.ongoingCallHolder.animate()
                .alpha(0f)
                .translationY(20f * resources.displayMetrics.density)
                .setDuration(180L)
                .withEndAction {
                    binding.ongoingCallHolder.beGone()
                    binding.ongoingCallHolder.alpha = 1f
                    binding.ongoingCallHolder.translationY = 0f
                }
                .start()
        }
        if (binding.callEnd.isVisible()) {
            binding.callEnd.animate().cancel()
            binding.callEnd.animate()
                .alpha(0f)
                .scaleX(0.82f)
                .scaleY(0.82f)
                .setDuration(180L)
                .withEndAction {
                    binding.callEnd.beGone()
                    binding.callEnd.alpha = 1f
                    binding.callEnd.scaleX = 1f
                    binding.callEnd.scaleY = 1f
                }
                .start()
        }

        startRingingAtmosphere()

        binding.incomingCallHolder.animate().cancel()
        if (!binding.incomingCallHolder.isVisible() || binding.incomingCallHolder.alpha < 0.99f) {
            if (!binding.incomingCallHolder.isVisible()) {
                binding.incomingCallSlider.reset()
                binding.incomingCallHolder.alpha = 0f
                binding.incomingCallHolder.translationY = 24f * resources.displayMetrics.density
                binding.incomingCallHolder.scaleX = 0.96f
                binding.incomingCallHolder.scaleY = 0.96f
                binding.incomingCallHolder.beVisible()
            }
            binding.incomingCallHolder.animate()
                .alpha(1f)
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(240L)
                .setInterpolator(DecelerateInterpolator(1.5f))
                .start()
        }
    }

    private fun callHeld() {
        enableProximitySensor()
        stopRingingAtmosphere()
        animateOutIncomingUI()
        animateInOngoingUI()
        callDurationHandler.removeCallbacks(updateCallDurationTask)
        syncHoldUI(true)
    }

    private fun callStarted() {
        enableProximitySensor()
        stopRingingAtmosphere()
        animateOutIncomingUI()
        animateInOngoingUI()
        syncHoldUI(false)
        callDurationHandler.removeCallbacks(updateCallDurationTask)
        callDurationHandler.post(updateCallDurationTask)
    }

    private fun showPhoneAccountPicker() {
        if (callContact != null) {
            getHandleToUse(intent, callContact!!.number) { handle ->
                CallManager.getPrimaryCall()?.phoneAccountSelected(handle, false)
            }
        }
    }

    private fun endCall() {
        val targetCall = CallManager.getRingingCall() ?: CallManager.getPrimaryCall()
        val hasRemainingCall = CallManager.hasOtherLiveCalls(excluding = targetCall)

        CallManager.reject()

        // If another call is still active or on hold (e.g. declining a waiting call or ending 1 of 2 calls),
        // stay in CallActivity and let CallManager transition smoothly back to the remaining call.
        if (hasRemainingCall) {
            return
        }

        disableProximitySensor()
        audioRouteChooserDialog?.dismissAllowingStateLoss()

        if (isCallEnded) {
            safeFinishAndRemoveTask()
            return
        }

        try {
            audioManager.mode = AudioManager.MODE_NORMAL
        } catch (ignored: Exception) {
        }

        isCallEnded = true
        runOnUiThread {
            if (callDuration > 0) {
                disableAllActionButtons()
                @SuppressLint("SetTextI18n")
                binding.callStatusLabel.text = "${callDuration.getFormattedDuration()} (${getString(R.string.call_ended)})"
                Handler(mainLooper).postDelayed(1200) {
                    safeFinishAndRemoveTask()
                }
            } else {
                disableAllActionButtons()
                binding.callStatusLabel.text = getString(R.string.call_ended)
                finish()
            }
        }
    }

    private fun safeFinishAndRemoveTask() {
        try {
            if (intent != null) {
                finishAndRemoveTask()
            } else {
                finish()
            }
        } catch (_: Exception) {
            finish()
        }
    }

    private val callCallback = object : CallManagerListener {
        override fun onStateChanged() {
            updateState()
        }

        override fun onAudioStateChanged(audioState: AudioRoute) {
            updateCallAudioState(audioState)
        }

        override fun onPrimaryCallChanged(call: Call) {
            callDurationHandler.removeCallbacks(updateCallDurationTask)
            updateCallContactInfo(call)
            updateState()
        }
    }

    private val updateCallDurationTask = object : Runnable {
        override fun run() {
            callDuration = CallManager.getPrimaryCall().getCallDuration()
            if (!isCallEnded) {
                binding.callStatusLabel.text = callDuration.getFormattedDuration()
                callDurationHandler.postDelayed(this, 1000)
            }
        }
    }

    @SuppressLint("NewApi")
    private fun addLockScreenFlags() {
        if (isOreoMr1Plus()) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                    or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                    or WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
                    or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            )
        }

        if (isOreoPlus()) {
            (getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).requestDismissKeyguard(this, null)
        } else {
            window.addFlags(WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD)
        }

        try {
            val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
            screenOnWakeLock = powerManager.newWakeLock(PowerManager.FULL_WAKE_LOCK, "com.biscphone:full_wake_lock")
            screenOnWakeLock!!.acquire(5 * 1000L)
        } catch (e: Exception) {
        }
    }

    private fun enableProximitySensor() {
        if (!config.disableProximitySensor && (proximityWakeLock == null || proximityWakeLock?.isHeld == false)) {
            val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
            proximityWakeLock = powerManager.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "com.biscphone:wake_lock")
            proximityWakeLock!!.acquire(60 * MINUTE_SECONDS * 1000L)
        }
    }

    private fun disableProximitySensor() {
        if (proximityWakeLock?.isHeld == true) {
            proximityWakeLock!!.release()
        }
    }

    private fun disableAllActionButtons() {
        (binding.ongoingCallHolder.children + binding.callEnd)
            .filter { it is ImageView && it.isVisible() }
            .forEach { view ->
                setActionButtonEnabled(button = view as ImageView, enabled = false)
            }
    }

    private fun setActionButtonEnabled(button: ImageView, enabled: Boolean) {
        button.apply {
            isEnabled = enabled
            alpha = if (enabled) 1.0f else LOWER_ALPHA
        }
    }

    private fun getActiveButtonColor() = getProperPrimaryColor()

    private fun getInactiveButtonColor() = getProperTextColor().adjustAlpha(0.10f)

    private fun toggleButtonColor(view: ImageView, enabled: Boolean) {
        if (enabled) {
            val primaryColor = getProperPrimaryColor()
            view.background = com.biscphone.helpers.BiscuitEasterEgg.createAccentGradientDrawable(
                primaryColor = primaryColor,
                isOval = true
            )
            view.applyColorFilter(primaryColor.getContrastColor())
        } else {
            view.setBackgroundResource(R.drawable.bg_call_control_glass)
            view.applyColorFilter(getProperBackgroundColor().getContrastColor())
        }
    }

    private fun clearChar(view: View) {
        binding.dialpadInput.dispatchKeyEvent(binding.dialpadInput.getKeyEvent(KeyEvent.KEYCODE_DEL))
    }

    private fun clearInput(): Boolean {
        binding.dialpadInput.setText("");
        return true;
    }
}
