package com.biscphone.helpers

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.telecom.Call
import android.telecom.CallAudioState
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import com.biscphone.commons.extensions.applyColorFilter
import com.biscphone.commons.extensions.beGone
import com.biscphone.commons.extensions.beVisible
import com.biscphone.commons.extensions.getFormattedDuration
import com.biscphone.R
import com.biscphone.activities.CallActivity
import com.biscphone.databinding.LayoutCallIslandBinding
import com.biscphone.databinding.LayoutCallOverlayBinding
import com.biscphone.extensions.audioManager
import com.biscphone.extensions.getCallDuration
import com.biscphone.models.AudioRoute
import com.biscphone.models.Events
import org.greenrobot.eventbus.EventBus
import org.greenrobot.eventbus.Subscribe
import org.greenrobot.eventbus.ThreadMode
import kotlin.math.abs

class CallOverlayManager(private val context: Context) : CallManagerListener {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val callContactAvatarHelper = CallContactAvatarHelper(context)
    private val mainHandler = Handler(Looper.getMainLooper())

    private var incomingBinding: LayoutCallOverlayBinding? = null
    private var islandBinding: LayoutCallIslandBinding? = null
    private var currentLayoutParams: WindowManager.LayoutParams? = null
    private var isIslandExpanded = false
    private var islandOffsetX = 0
    private var isListenerRegistered = false

    private val autoCollapseRunnable = Runnable {
        if (isIslandExpanded) {
            setIslandExpanded(false)
        }
    }

    private val pulseRunnable = object : Runnable {
        override fun run() {
            val dot = islandBinding?.islandLiveDot ?: return
            dot.animate()
                .alpha(0.32f)
                .scaleX(0.78f)
                .scaleY(0.78f)
                .setDuration(650L)
                .withEndAction {
                    dot.animate()
                        .alpha(1f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(650L)
                        .start()
                }
                .start()
            mainHandler.postDelayed(this, 1400L)
        }
    }

    private val timerRunnable = object : Runnable {
        override fun run() {
            val binding = islandBinding ?: return
            val call = CallManager.getPrimaryCall() ?: return
            val state = CallManager.getState()
            if (state == Call.STATE_DISCONNECTED || state == Call.STATE_DISCONNECTING) {
                hideOverlay()
                return
            }
            updateIslandStatusText(binding, call, state)
            mainHandler.postDelayed(this, 1000L)
        }
    }

    init {
        CallManager.addListener(this)
        if (!EventBus.getDefault().isRegistered(this)) {
            EventBus.getDefault().register(this)
        }
        isListenerRegistered = true
    }

    fun showOverlay() {
        mainHandler.post {
            if (!Settings.canDrawOverlays(context)) return@post
            if (CallActivity.isActivityVisible) return@post

            val call = CallManager.getPrimaryCall() ?: return@post
            val state = CallManager.getState()
            if (state == Call.STATE_DISCONNECTED || state == Call.STATE_DISCONNECTING) {
                hideOverlay()
                return@post
            }

            if (state == Call.STATE_RINGING) {
                showIncomingBanner(call)
            } else {
                showDynamicIsland(call, state)
            }
        }
    }

    private fun showIncomingBanner(call: Call) {
        if (islandBinding != null) {
            removeIslandView()
        }
        if (incomingBinding != null) {
            bindIncomingData(incomingBinding!!, call)
            return
        }

        val inflater = LayoutInflater.from(context)
        val binding = LayoutCallOverlayBinding.inflate(inflater)
        incomingBinding = binding

        val layoutParams = createBaseLayoutParams(
            width = WindowManager.LayoutParams.MATCH_PARENT,
            topMarginPx = context.resources.getDimensionPixelSize(R.dimen.overlay_top_margin),
            watchOutsideTouch = false
        )
        currentLayoutParams = layoutParams

        binding.overlayDeclineButton.setOnClickListener {
            CallManager.reject()
            if (!CallManager.hasOtherLiveCalls(excluding = call)) {
                hideOverlay()
            }
        }

        binding.overlayAcceptButton.setOnClickListener {
            CallManager.accept()
            // Morph smoothly into the compact Dynamic Island pill so user stays uninterrupted
            mainHandler.postDelayed({
                val primary = CallManager.getPrimaryCall()
                if (primary != null && !CallActivity.isActivityVisible) {
                    showDynamicIsland(primary, CallManager.getState())
                }
            }, 150L)
        }

        binding.overlayCard.setOnClickListener {
            context.startActivity(CallActivity.getStartIntent(context))
            hideOverlay()
        }

        bindIncomingData(binding, call)

        try {
            windowManager.addView(binding.root, layoutParams)
        } catch (_: Exception) {
            incomingBinding = null
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showDynamicIsland(call: Call, state: Int?) {
        if (incomingBinding != null) {
            removeIncomingView()
        }
        if (islandBinding != null) {
            bindIslandData(islandBinding!!, call, state)
            return
        }

        val inflater = LayoutInflater.from(context)
        val binding = LayoutCallIslandBinding.inflate(inflater)
        islandBinding = binding
        isIslandExpanded = false

        val topMarginPx = (8 * context.resources.displayMetrics.density).toInt()
        val layoutParams = createBaseLayoutParams(
            width = WindowManager.LayoutParams.WRAP_CONTENT,
            topMarginPx = topMarginPx,
            watchOutsideTouch = false
        ).apply {
            x = islandOffsetX
        }
        currentLayoutParams = layoutParams

        // Tap collapsed pill to expand; drag horizontally to reposition around camera/game HUD
        var downRawX = 0f
        var startOffsetX = 0
        var dragged = false
        val dragSlopPx = (10 * context.resources.displayMetrics.density)

        binding.islandCollapsedPill.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    startOffsetX = islandOffsetX
                    dragged = false
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    if (abs(dx) > dragSlopPx) {
                        dragged = true
                    }
                    if (dragged) {
                        val maxShift = (context.resources.displayMetrics.widthPixels * 0.30f).toInt()
                        islandOffsetX = (startOffsetX + dx.toInt()).coerceIn(-maxShift, maxShift)
                        currentLayoutParams?.let { lp ->
                            lp.x = islandOffsetX
                            try {
                                windowManager.updateViewLayout(binding.root, lp)
                            } catch (_: Exception) {
                            }
                        }
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    if (!dragged) {
                        setIslandExpanded(true)
                    }
                    true
                }

                else -> false
            }
        }

        // Collapse automatically when user taps outside while expanded (never blocking the underlying app/game)
        binding.islandRoot.setOnTouchListener { _, event ->
            if (isIslandExpanded && event.action == MotionEvent.ACTION_OUTSIDE) {
                setIslandExpanded(false)
            }
            false
        }

        binding.islandExpandedHeader.setOnClickListener {
            context.startActivity(CallActivity.getStartIntent(context))
            hideOverlay()
        }

        binding.islandOpenFullscreen.setOnClickListener {
            context.startActivity(CallActivity.getStartIntent(context))
            hideOverlay()
        }

        binding.islandBtnMute.setOnClickListener {
            val newMuted = !context.audioManager.isMicrophoneMute
            context.audioManager.isMicrophoneMute = newMuted
            CallManager.inCallService?.setMuted(newMuted)
            syncIslandQuickControls(binding, CallManager.getState())
            scheduleAutoCollapse()
        }

        binding.islandBtnSpeaker.setOnClickListener {
            val isSpeaker = CallManager.getCallAudioRoute() == AudioRoute.SPEAKER
            val newRoute = if (isSpeaker) CallAudioState.ROUTE_WIRED_OR_EARPIECE else CallAudioState.ROUTE_SPEAKER
            CallManager.setAudioRoute(newRoute)
            syncIslandQuickControls(binding, CallManager.getState())
            scheduleAutoCollapse()
        }

        binding.islandBtnHold.setOnClickListener {
            CallManager.toggleHold()
            syncIslandQuickControls(binding, CallManager.getState())
            scheduleAutoCollapse()
        }

        binding.islandBtnEnd.setOnClickListener {
            CallManager.reject()
            if (!CallManager.hasOtherLiveCalls(excluding = call)) {
                hideOverlay()
            }
        }

        bindIslandData(binding, call, state)

        // Subtle entrance pop for Dynamic Island pill
        binding.islandCollapsedPill.scaleX = 0.72f
        binding.islandCollapsedPill.scaleY = 0.72f
        binding.islandCollapsedPill.alpha = 0f

        try {
            windowManager.addView(binding.root, layoutParams)
            binding.islandCollapsedPill.animate()
                .scaleX(1f)
                .scaleY(1f)
                .alpha(1f)
                .setDuration(240L)
                .setInterpolator(OvershootInterpolator(1.3f))
                .start()
            mainHandler.removeCallbacks(timerRunnable)
            mainHandler.post(timerRunnable)
            mainHandler.removeCallbacks(pulseRunnable)
            mainHandler.postDelayed(pulseRunnable, 400L)
        } catch (_: Exception) {
            islandBinding = null
        }
    }

    private fun setIslandExpanded(expanded: Boolean) {
        val binding = islandBinding ?: return
        isIslandExpanded = expanded
        mainHandler.removeCallbacks(autoCollapseRunnable)

        currentLayoutParams?.let { lp ->
            lp.flags = if (expanded) {
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
            } else {
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            }
            lp.x = if (expanded) 0 else islandOffsetX
            try {
                windowManager.updateViewLayout(binding.root, lp)
            } catch (_: Exception) {
            }
        }

        if (expanded) {
            binding.islandCollapsedPill.beGone()
            binding.islandExpandedCard.apply {
                scaleX = 0.78f
                scaleY = 0.72f
                alpha = 0f
                beVisible()
                animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .alpha(1f)
                    .setDuration(220L)
                    .setInterpolator(OvershootInterpolator(1.15f))
                    .start()
            }
            syncIslandQuickControls(binding, CallManager.getState())
            scheduleAutoCollapse()
        } else {
            binding.islandExpandedCard.beGone()
            binding.islandCollapsedPill.apply {
                scaleX = 0.88f
                scaleY = 0.88f
                alpha = 0f
                beVisible()
                animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .alpha(1f)
                    .setDuration(180L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            }
        }
    }

    private fun scheduleAutoCollapse() {
        mainHandler.removeCallbacks(autoCollapseRunnable)
        mainHandler.postDelayed(autoCollapseRunnable, 5000L)
    }

    private fun createBaseLayoutParams(
        width: Int,
        topMarginPx: Int,
        watchOutsideTouch: Boolean
    ): WindowManager.LayoutParams {
        val baseFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            if (watchOutsideTouch) WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH else 0

        return WindowManager.LayoutParams(
            width,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            },
            baseFlags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = topMarginPx
        }
    }

    fun updateOverlay() {
        mainHandler.post {
            if (CallActivity.isActivityVisible) {
                hideOverlay()
                return@post
            }

            val call = CallManager.getPrimaryCall()
            val state = CallManager.getState()
            if (call == null || state == Call.STATE_DISCONNECTED || state == Call.STATE_DISCONNECTING) {
                hideOverlay()
                return@post
            }

            if (state == Call.STATE_RINGING) {
                if (incomingBinding != null) {
                    bindIncomingData(incomingBinding!!, call)
                } else if (islandBinding != null) {
                    showIncomingBanner(call)
                }
            } else {
                if (islandBinding != null) {
                    bindIslandData(islandBinding!!, call, state)
                } else if (incomingBinding != null) {
                    showDynamicIsland(call, state)
                }
            }
        }
    }

    private fun bindIncomingData(binding: LayoutCallOverlayBinding, call: Call) {
        getCallContact(context.applicationContext, call) { contact ->
            mainHandler.post {
                if (incomingBinding !== binding) return@post
                var name = contact.name.ifEmpty { context.getString(R.string.unknown_caller) }
                if (contact.numberLabel.isNotEmpty()) {
                    name += " • ${contact.numberLabel}"
                }
                binding.overlayCallerName.text = name
                binding.overlayCallStatus.text = context.getString(R.string.is_calling)
                binding.overlayAcceptButton.beVisible()

                val avatar = callContactAvatarHelper.getCallContactAvatar(contact)
                if (avatar != null) {
                    binding.overlayAvatar.setImageBitmap(callContactAvatarHelper.getCircularBitmap(avatar))
                } else {
                    binding.overlayAvatar.setImageResource(R.drawable.ic_person_vector)
                }
            }
        }
    }

    private fun bindIslandData(binding: LayoutCallIslandBinding, call: Call, state: Int?) {
        updateIslandStatusText(binding, call, state)
        syncIslandQuickControls(binding, state)

        getCallContact(context.applicationContext, call) { contact ->
            mainHandler.post {
                if (islandBinding !== binding) return@post
                val fullName = contact.name.ifEmpty { context.getString(R.string.unknown_caller) }
                val shortName = fullName.substringBefore(" ").ifEmpty { fullName }
                binding.islandCollapsedName.text = shortName
                binding.islandExpandedName.text = fullName

                val avatar = callContactAvatarHelper.getCallContactAvatar(contact)
                if (avatar != null) {
                    val circular = callContactAvatarHelper.getCircularBitmap(avatar)
                    binding.islandMiniAvatar.setPadding(0, 0, 0, 0)
                    binding.islandMiniAvatar.background = null
                    binding.islandMiniAvatar.setImageBitmap(circular)

                    binding.islandExpandedAvatar.setPadding(0, 0, 0, 0)
                    binding.islandExpandedAvatar.background = null
                    binding.islandExpandedAvatar.setImageBitmap(circular)
                } else {
                    binding.islandMiniAvatar.setImageResource(R.drawable.ic_person_vector)
                    binding.islandExpandedAvatar.setImageResource(R.drawable.ic_person_vector)
                }
            }
        }
    }

    private fun updateIslandStatusText(binding: LayoutCallIslandBinding, call: Call, state: Int?) {
        val accentColor: Int
        val compactLabel: String
        val expandedLabel: String

        when (state) {
            Call.STATE_DIALING, Call.STATE_CONNECTING -> {
                accentColor = context.getColor(R.color.pastel_blue)
                compactLabel = context.getString(R.string.dialing)
                expandedLabel = context.getString(R.string.dialing)
            }

            Call.STATE_HOLDING -> {
                accentColor = context.getColor(R.color.pastel_lavender)
                compactLabel = context.getString(R.string.call_on_hold)
                expandedLabel = context.getString(R.string.call_on_hold)
            }

            else -> {
                accentColor = context.getColor(R.color.pastel_mint)
                val durationStr = call.getCallDuration().getFormattedDuration()
                compactLabel = durationStr
                expandedLabel = "$durationStr • ${context.getString(R.string.ongoing_call)}"
            }
        }

        binding.islandCollapsedTimer.text = compactLabel
        binding.islandCollapsedTimer.setTextColor(accentColor)
        binding.islandExpandedStatus.text = expandedLabel
        binding.islandExpandedStatus.setTextColor(accentColor)
        binding.islandLiveDot.background?.mutate()?.setTint(accentColor)
    }

    private fun syncIslandQuickControls(binding: LayoutCallIslandBinding, state: Int?) {
        val isMuted = context.audioManager.isMicrophoneMute
        val isSpeaker = CallManager.getCallAudioRoute() == AudioRoute.SPEAKER
        val isOnHold = state == Call.STATE_HOLDING

        styleQuickButton(binding.islandBtnMute, isMuted)
        styleQuickButton(binding.islandBtnSpeaker, isSpeaker)
        styleQuickButton(binding.islandBtnHold, isOnHold)
    }

    private fun styleQuickButton(button: View, active: Boolean) {
        if (button !is android.widget.ImageView) return
        if (active) {
            button.setBackgroundResource(R.drawable.bg_call_control_active)
            button.applyColorFilter(context.getColor(R.color.text_on_pastel))
        } else {
            button.setBackgroundResource(R.drawable.bg_call_control_glass)
            button.applyColorFilter(context.getColor(R.color.text_primary_dark))
        }
    }

    private fun removeIncomingView() {
        val binding = incomingBinding ?: return
        try {
            windowManager.removeView(binding.root)
        } catch (_: Exception) {
        } finally {
            incomingBinding = null
        }
    }

    private fun removeIslandView() {
        mainHandler.removeCallbacks(timerRunnable)
        mainHandler.removeCallbacks(pulseRunnable)
        mainHandler.removeCallbacks(autoCollapseRunnable)
        isIslandExpanded = false
        val binding = islandBinding ?: return
        try {
            windowManager.removeView(binding.root)
        } catch (_: Exception) {
        } finally {
            islandBinding = null
        }
    }

    fun hideOverlay() {
        mainHandler.post {
            removeIncomingView()
            removeIslandView()
            currentLayoutParams = null
        }
    }

    fun destroy() {
        hideOverlay()
        if (isListenerRegistered) {
            CallManager.removeListener(this)
            if (EventBus.getDefault().isRegistered(this)) {
                EventBus.getDefault().unregister(this)
            }
            isListenerRegistered = false
        }
    }

    override fun onStateChanged() {
        val state = CallManager.getState()
        if (state == Call.STATE_DISCONNECTED || state == Call.STATE_DISCONNECTING) {
            hideOverlay()
        } else if (incomingBinding != null || islandBinding != null) {
            updateOverlay()
        }
    }

    override fun onAudioStateChanged(audioState: AudioRoute) {
        mainHandler.post {
            islandBinding?.let { syncIslandQuickControls(it, CallManager.getState()) }
        }
    }

    override fun onPrimaryCallChanged(call: Call) {
        val state = CallManager.getState()
        if (state == Call.STATE_DISCONNECTED || state == Call.STATE_DISCONNECTING) {
            hideOverlay()
        } else if (incomingBinding != null || islandBinding != null) {
            updateOverlay()
        }
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    fun onCallActivityResumed(event: Events.CallActivityResumed) {
        hideOverlay()
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    fun onCallActivityPaused(event: Events.CallActivityPaused) {
        if (CallManager.getPrimaryCall() != null && Settings.canDrawOverlays(context)) {
            val state = CallManager.getState()
            if (state != Call.STATE_DISCONNECTED && state != Call.STATE_DISCONNECTING) {
                showOverlay()
            }
        }
    }
}
