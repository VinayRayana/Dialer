package org.fossify.phone.helpers

import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.telecom.Call
import android.view.Gravity
import android.view.LayoutInflater
import android.view.WindowManager
import org.fossify.commons.extensions.beGone
import org.fossify.commons.extensions.beVisible
import org.fossify.phone.R
import org.fossify.phone.activities.CallActivity
import org.fossify.phone.databinding.LayoutCallOverlayBinding
import org.fossify.phone.models.AudioRoute
import org.fossify.phone.models.Events
import org.greenrobot.eventbus.EventBus
import org.greenrobot.eventbus.Subscribe
import org.greenrobot.eventbus.ThreadMode

class CallOverlayManager(private val context: Context) : CallManagerListener {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val callContactAvatarHelper = CallContactAvatarHelper(context)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var overlayBinding: LayoutCallOverlayBinding? = null
    private var isListenerRegistered = false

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

            if (overlayBinding != null) {
                updateOverlay()
                return@post
            }

            val inflater = LayoutInflater.from(context)
            val binding = LayoutCallOverlayBinding.inflate(inflater)
            overlayBinding = binding

            val layoutParams = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                } else {
                    @Suppress("DEPRECATION")
                    WindowManager.LayoutParams.TYPE_PHONE
                },
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = context.resources.getDimensionPixelSize(R.dimen.overlay_top_margin)
                windowAnimations = android.R.style.Animation_Toast
            }

            binding.overlayDeclineButton.setOnClickListener {
                CallManager.reject()
                hideOverlay()
            }

            binding.overlayAcceptButton.setOnClickListener {
                CallManager.accept()
                updateOverlay()
            }

            binding.overlayCard.setOnClickListener {
                val intent = CallActivity.getStartIntent(context)
                context.startActivity(intent)
                hideOverlay()
            }

            bindCallData(binding, call, state)

            try {
                windowManager.addView(binding.root, layoutParams)
            } catch (_: Exception) {
                overlayBinding = null
            }
        }
    }

    fun updateOverlay() {
        mainHandler.post {
            val binding = overlayBinding ?: return@post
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

            bindCallData(binding, call, state)
        }
    }

    private fun bindCallData(binding: LayoutCallOverlayBinding, call: Call, state: Int) {
    private fun bindCallData(binding: LayoutCallOverlayBinding, call: Call, state: Int?) {
        getCallContact(context.applicationContext, call) { contact ->
            mainHandler.post {
                var name = contact.name.ifEmpty { context.getString(R.string.unknown_caller) }
                if (contact.numberLabel.isNotEmpty()) {
                    name += " • ${contact.numberLabel}"
                }
                binding.overlayCallerName.text = name

                val avatar = callContactAvatarHelper.getCallContactAvatar(contact)
                if (avatar != null) {
                    binding.overlayAvatar.setImageBitmap(callContactAvatarHelper.getCircularBitmap(avatar))
                } else {
                    binding.overlayAvatar.setImageResource(R.drawable.ic_person_vector)
                }

                when (state) {
                    Call.STATE_RINGING -> {
                        binding.overlayCallStatus.text = context.getString(R.string.is_calling)
                        binding.overlayAcceptButton.beVisible()
                    }
                    Call.STATE_DIALING -> {
                        binding.overlayCallStatus.text = context.getString(R.string.dialing)
                        binding.overlayAcceptButton.beGone()
                    }
                    else -> {
                        binding.overlayCallStatus.text = context.getString(R.string.ongoing_call)
                        binding.overlayAcceptButton.beGone()
                    }
                }
            }
        }
    }

    fun hideOverlay() {
        mainHandler.post {
            val binding = overlayBinding ?: return@post
            try {
                windowManager.removeView(binding.root)
            } catch (_: Exception) {
            } finally {
                overlayBinding = null
            }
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
        } else if (overlayBinding != null) {
            updateOverlay()
        }
    }

    override fun onAudioStateChanged(audioState: AudioRoute) {}

    override fun onPrimaryCallChanged(call: Call) {
        val state = CallManager.getState()
        if (state == Call.STATE_DISCONNECTED || state == Call.STATE_DISCONNECTING) {
            hideOverlay()
        } else if (overlayBinding != null) {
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
