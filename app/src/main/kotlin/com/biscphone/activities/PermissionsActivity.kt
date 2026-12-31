package com.biscphone.activities

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.telecom.TelecomManager
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.biscphone.R
import com.biscphone.commons.extensions.adjustAlpha
import com.biscphone.commons.extensions.applyColorFilter
import com.biscphone.commons.extensions.beGone
import com.biscphone.commons.extensions.beVisible
import com.biscphone.commons.extensions.beVisibleIf
import com.biscphone.commons.extensions.canUseFullScreenIntent
import com.biscphone.commons.extensions.getContrastColor
import com.biscphone.commons.extensions.getProperBackgroundColor
import com.biscphone.commons.extensions.getProperPrimaryColor
import com.biscphone.commons.extensions.getProperTextColor
import com.biscphone.commons.extensions.isDefaultDialer
import com.biscphone.commons.extensions.openFullScreenIntentSettings
import com.biscphone.commons.extensions.toast
import com.biscphone.commons.extensions.updateTextColors
import com.biscphone.commons.extensions.viewBinding
import com.biscphone.commons.helpers.isQPlus
import com.biscphone.commons.helpers.isTiramisuPlus
import com.biscphone.commons.helpers.isUpsideDownCakePlus
import com.biscphone.databinding.ActivityPermissionsBinding
import com.biscphone.extensions.config
import com.biscphone.helpers.BiscuitEasterEgg

class PermissionsActivity : SimpleActivity() {
    companion object {
        const val EXTRA_FROM_SETTINGS = "extra_from_settings"

        fun getCoreRuntimePermissions(): Array<String> = buildList {
            add(Manifest.permission.READ_CONTACTS)
            add(Manifest.permission.WRITE_CONTACTS)
            add(Manifest.permission.READ_CALL_LOG)
            add(Manifest.permission.WRITE_CALL_LOG)
            add(Manifest.permission.CALL_PHONE)
            add(Manifest.permission.READ_PHONE_STATE)
            add(Manifest.permission.ANSWER_PHONE_CALLS)
            if (isTiramisuPlus()) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()

        fun hasAllCoreRuntimePermissions(context: Context): Boolean {
            return getCoreRuntimePermissions().all { perm ->
                ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
            }
        }

        fun hasMissingCoreRuntimePermissions(context: Context): Array<String> {
            return getCoreRuntimePermissions().filter { perm ->
                ContextCompat.checkSelfPermission(context, perm) != PackageManager.PERMISSION_GRANTED
            }.toTypedArray()
        }

        fun isCallerIdRoleAvailable(context: Context): Boolean {
            if (!isQPlus()) return false
            val roleManager = context.getSystemService(RoleManager::class.java) ?: return false
            return roleManager.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING)
        }

        fun isCallerIdRoleHeld(context: Context): Boolean {
            if (!isQPlus()) return true
            val roleManager = context.getSystemService(RoleManager::class.java) ?: return false
            return !roleManager.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING) ||
                roleManager.isRoleHeld(RoleManager.ROLE_CALL_SCREENING)
        }

        fun hasAllRequiredPermissions(context: Context): Boolean {
            return context.isDefaultDialer() &&
                hasAllCoreRuntimePermissions(context) &&
                context.canUseFullScreenIntent()
        }

        fun needsRequiredPermissions(context: Context): Boolean {
            return !hasAllRequiredPermissions(context)
        }
    }

    private val binding by viewBinding(ActivityPermissionsBinding::inflate)
    private var isFromSettings = false

    // Guided auto-advance state (each step prompted at most once per guided run so it never loops)
    private var isGuidedFlow = false
    private var guidedPromptedDialer = false
    private var guidedPromptedCore = false
    private var guidedPromptedFullScreen = false
    private var guidedPromptedCallerId = false
    private var waitingForFullScreenReturn = false
    private var hasPromptedCoreOnce = false

    private val defaultDialerLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            refreshStatusUI()
            if (isGuidedFlow) {
                if (isDefaultDialer()) {
                    advanceGuidedFlow()
                } else {
                    isGuidedFlow = false
                }
            }
        }

    private val corePermissionsLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            hasPromptedCoreOnce = true
            refreshStatusUI()
            if (isGuidedFlow) {
                if (hasAllCoreRuntimePermissions(this)) {
                    advanceGuidedFlow()
                } else {
                    isGuidedFlow = false
                }
            }
        }

    private val callerIdRoleLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            refreshStatusUI()
            if (isGuidedFlow) {
                isGuidedFlow = false
                if (!isFromSettings && hasAllRequiredPermissions(this)) {
                    finishWithSuccess()
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(binding.root)

        isFromSettings = intent.getBooleanExtra(EXTRA_FROM_SETTINGS, false)

        setupEdgeToEdge(
            padTopSystem = listOf(binding.permissionsTopBar),
            padBottomSystem = listOf(binding.permissionsBottomBar)
        )

        binding.apply {
            if (isFromSettings) {
                permissionsBackBtn.beVisible()
                permissionsSkipBtn.beGone()
            } else {
                permissionsBackBtn.beGone()
                permissionsSkipBtn.beVisible()
            }

            permissionsBackBtn.setOnClickListener { finishWithSuccess() }
            permissionsSkipBtn.setOnClickListener { finishWithSuccess() }

            permCardDefaultDialer.setOnClickListener {
                isGuidedFlow = false
                requestDefaultDialerRole()
            }

            permCardCore.setOnClickListener {
                isGuidedFlow = false
                requestCoreRuntimePermissions()
            }

            permCardFullscreen.setOnClickListener {
                isGuidedFlow = false
                requestFullScreenIntentPermission()
            }

            permCardCallerId.setOnClickListener {
                isGuidedFlow = false
                requestCallerIdRole()
            }

            permissionsCtaButton.setOnClickListener { btn ->
                btn.animate().cancel()
                btn.animate()
                    .scaleX(0.96f)
                    .scaleY(0.96f)
                    .setDuration(70L)
                    .withEndAction {
                        btn.animate().scaleX(1f).scaleY(1f).setDuration(120L).start()
                        onPrimaryCtaClicked()
                    }
                    .start()
            }

            permCardFullscreen.beVisibleIf(isUpsideDownCakePlus())
            permCardCallerId.beVisibleIf(isCallerIdRoleAvailable(this@PermissionsActivity))
        }

        applyBaseThemeStyling()
        refreshStatusUI()
        animateEntrance()
    }

    override fun onResume() {
        super.onResume()
        refreshStatusUI()
        if (waitingForFullScreenReturn) {
            waitingForFullScreenReturn = false
            if (isGuidedFlow) {
                if (canUseFullScreenIntent()) {
                    advanceGuidedFlow()
                } else {
                    isGuidedFlow = false
                }
            }
        }
    }

    private fun onPrimaryCtaClicked() {
        if (hasAllRequiredPermissions(this)) {
            finishWithSuccess()
            return
        }

        isGuidedFlow = true
        guidedPromptedDialer = false
        guidedPromptedCore = false
        guidedPromptedFullScreen = false
        guidedPromptedCallerId = false
        advanceGuidedFlow()
    }

    private fun advanceGuidedFlow() {
        when {
            !isDefaultDialer() && !guidedPromptedDialer -> {
                guidedPromptedDialer = true
                requestDefaultDialerRole()
            }

            !hasAllCoreRuntimePermissions(this) && !guidedPromptedCore -> {
                guidedPromptedCore = true
                requestCoreRuntimePermissions()
            }

            isUpsideDownCakePlus() && !canUseFullScreenIntent() && !guidedPromptedFullScreen -> {
                guidedPromptedFullScreen = true
                waitingForFullScreenReturn = true
                requestFullScreenIntentPermission()
            }

            isCallerIdRoleAvailable(this) && !isCallerIdRoleHeld(this) && !guidedPromptedCallerId -> {
                guidedPromptedCallerId = true
                requestCallerIdRole()
            }

            else -> {
                isGuidedFlow = false
                if (!isFromSettings && hasAllRequiredPermissions(this)) {
                    finishWithSuccess()
                }
            }
        }
    }

    @SuppressLint("InlinedApi")
    private fun requestDefaultDialerRole() {
        if (isDefaultDialer()) {
            refreshStatusUI()
            return
        }

        if (isQPlus()) {
            val roleManager = getSystemService(RoleManager::class.java)
            if (roleManager != null && roleManager.isRoleAvailable(RoleManager.ROLE_DIALER)) {
                try {
                    defaultDialerLauncher.launch(roleManager.createRequestRoleIntent(RoleManager.ROLE_DIALER))
                    return
                } catch (_: Exception) {
                }
            }
        }

        try {
            val intent = Intent(TelecomManager.ACTION_CHANGE_DEFAULT_DIALER).apply {
                putExtra(TelecomManager.EXTRA_CHANGE_DEFAULT_DIALER_PACKAGE_NAME, packageName)
            }
            defaultDialerLauncher.launch(intent)
        } catch (_: ActivityNotFoundException) {
            toast(com.biscphone.commons.R.string.no_app_found)
        } catch (_: Exception) {
            openAppSettings()
        }
    }

    private fun requestCoreRuntimePermissions() {
        val missing = hasMissingCoreRuntimePermissions(this)
        if (missing.isEmpty()) {
            refreshStatusUI()
            return
        }

        val permanentlyDenied = hasPromptedCoreOnce && missing.none { perm ->
            shouldShowRequestPermissionRationale(perm)
        }
        if (permanentlyDenied) {
            openAppSettings()
            return
        }

        corePermissionsLauncher.launch(missing)
    }

    @SuppressLint("NewApi")
    private fun requestFullScreenIntentPermission() {
        if (!isUpsideDownCakePlus() || canUseFullScreenIntent()) {
            refreshStatusUI()
            return
        }
        try {
            openFullScreenIntentSettings(packageName)
        } catch (_: Exception) {
            openAppSettings()
        }
    }

    @SuppressLint("InlinedApi")
    private fun requestCallerIdRole() {
        if (!isQPlus() || isCallerIdRoleHeld(this)) {
            refreshStatusUI()
            return
        }
        val roleManager = getSystemService(RoleManager::class.java)
        if (roleManager != null && roleManager.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING)) {
            try {
                callerIdRoleLauncher.launch(roleManager.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING))
            } catch (_: Exception) {
                openAppSettings()
            }
        }
    }

    private fun openAppSettings() {
        try {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", packageName, null)
                startActivity(this)
            }
        } catch (_: Exception) {
        }
    }

    private fun finishWithSuccess() {
        setResult(Activity.RESULT_OK)
        finish()
    }

    private fun applyBaseThemeStyling() = binding.apply {
        val bgColor = getProperBackgroundColor()
        val textColor = getProperTextColor()
        val primaryColor = getProperPrimaryColor()
        val density = resources.displayMetrics.density
        val iconCornerPx = 14f * density

        permissionsRoot.setBackgroundColor(bgColor)
        updateTextColors(permissionsRoot)

        permissionsBackBtn.applyColorFilter(textColor)
        permissionsAppIcon.setImageResource(
            if (config.isToastedBiscuitThemeActive) R.mipmap.ic_launcher_amber else R.mipmap.ic_launcher
        )
        permissionsTitle.setTextColor(textColor)

        styleCardIcon(permIconDefaultDialer, primaryColor, iconCornerPx)
        styleCardIcon(permIconCore, getColor(R.color.pastel_blue), iconCornerPx)
        styleCardIcon(permIconFullscreen, getColor(R.color.pastel_lavender), iconCornerPx)
        styleCardIcon(permIconCallerId, getColor(R.color.pastel_coral), iconCornerPx)

        permissionsCtaButton.background = BiscuitEasterEgg.createAccentGradientDrawable(
            primaryColor = primaryColor,
            cornerRadiusPx = 26f * density,
            isOval = false
        )
        permissionsCtaButton.setTextColor(primaryColor.getContrastColor())
    }

    private fun refreshStatusUI() = binding.apply {
        val primaryColor = getProperPrimaryColor()
        val textColor = getProperTextColor()
        val density = resources.displayMetrics.density
        val pillRadiusPx = 12f * density

        val dialerGranted = isDefaultDialer()
        val coreGranted = hasAllCoreRuntimePermissions(this@PermissionsActivity)
        val fullScreenVisible = isUpsideDownCakePlus()
        val fullScreenGranted = canUseFullScreenIntent()
        val callerIdVisible = isCallerIdRoleAvailable(this@PermissionsActivity)
        val callerIdGranted = isCallerIdRoleHeld(this@PermissionsActivity)

        updateStatusBadge(permStatusDefaultDialer, dialerGranted, false, primaryColor, textColor, pillRadiusPx)
        updateStatusBadge(permStatusCore, coreGranted, false, primaryColor, textColor, pillRadiusPx)
        if (fullScreenVisible) {
            updateStatusBadge(permStatusFullscreen, fullScreenGranted, false, primaryColor, textColor, pillRadiusPx)
        }
        if (callerIdVisible) {
            updateStatusBadge(permStatusCallerId, callerIdGranted, true, primaryColor, textColor, pillRadiusPx)
        }

        val totalItems = 2 + (if (fullScreenVisible) 1 else 0) + (if (callerIdVisible) 1 else 0)
        val grantedItems = (if (dialerGranted) 1 else 0) +
            (if (coreGranted) 1 else 0) +
            (if (fullScreenVisible && fullScreenGranted) 1 else 0) +
            (if (callerIdVisible && callerIdGranted) 1 else 0)

        val allRequiredDone = dialerGranted && coreGranted && fullScreenGranted
        val allDone = grantedItems == totalItems

        permissionsProgressPill.text = if (allDone) {
            getString(R.string.permissions_progress_all_set)
        } else {
            getString(R.string.permissions_progress_ready, grantedItems, totalItems)
        }
        permissionsProgressPill.background = BiscuitEasterEgg.createSoftPillDrawable(
            primaryColor = if (allRequiredDone) primaryColor else textColor.adjustAlpha(0.55f),
            cornerRadiusPx = 12f * density
        )
        permissionsProgressPill.setTextColor(if (allRequiredDone) primaryColor else textColor)

        permissionsCtaButton.text = when {
            allRequiredDone && isFromSettings -> getString(R.string.permissions_done_cta)
            allRequiredDone -> getString(R.string.permissions_continue_cta)
            else -> getString(R.string.permissions_grant_cta)
        }

        if (!isFromSettings) {
            permissionsSkipBtn.beVisibleIf(!allRequiredDone)
        }
    }

    private fun updateStatusBadge(
        badge: TextView,
        granted: Boolean,
        isOptional: Boolean,
        primaryColor: Int,
        textColor: Int,
        radiusPx: Float
    ) {
        if (granted) {
            badge.text = "✓ ${getString(R.string.permissions_status_granted)}"
            badge.background = BiscuitEasterEgg.createSoftPillDrawable(primaryColor, radiusPx)
            badge.setTextColor(primaryColor)
        } else {
            badge.text = getString(
                if (isOptional) R.string.permissions_status_optional else R.string.permissions_status_allow
            )
            badge.background = BiscuitEasterEgg.createSoftPillDrawable(textColor.adjustAlpha(0.45f), radiusPx)
            badge.setTextColor(textColor.adjustAlpha(0.85f))
        }
    }

    private fun styleCardIcon(iconView: ImageView, accentColor: Int, cornerRadiusPx: Float) {
        iconView.background = BiscuitEasterEgg.createSoftPillDrawable(accentColor, cornerRadiusPx)
        iconView.applyColorFilter(accentColor)
    }

    private fun animateEntrance() = binding.apply {
        val views = listOf<View>(
            permissionsHero,
            permCardDefaultDialer,
            permCardCore,
            permCardFullscreen,
            permCardCallerId
        ).filter { it.visibility == View.VISIBLE }
        val offsetPx = 18f * resources.displayMetrics.density
        val interpolator = DecelerateInterpolator(1.6f)
        views.forEachIndexed { index, view ->
            view.alpha = 0f
            view.translationY = offsetPx
            view.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(index * 45L)
                .setDuration(260L)
                .setInterpolator(interpolator)
                .start()
        }
    }
}
