package com.biscphone.activities

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.animation.OvershootInterpolator
import com.biscphone.BuildConfig
import com.biscphone.R
import com.biscphone.commons.activities.FAQActivity
import com.biscphone.commons.activities.LicenseActivity
import com.biscphone.commons.extensions.beVisible
import com.biscphone.commons.extensions.beVisibleIf
import com.biscphone.commons.extensions.getProperBackgroundColor
import com.biscphone.commons.extensions.getProperPrimaryColor
import com.biscphone.commons.extensions.toast
import com.biscphone.commons.extensions.updateTextColors
import com.biscphone.commons.extensions.viewBinding
import com.biscphone.commons.helpers.APP_FAQ
import com.biscphone.commons.helpers.APP_ICON_IDS
import com.biscphone.commons.helpers.APP_LAUNCHER_NAME
import com.biscphone.commons.helpers.APP_LICENSES
import com.biscphone.commons.helpers.LICENSE_AUTOFITTEXTVIEW
import com.biscphone.commons.helpers.LICENSE_GLIDE
import com.biscphone.commons.helpers.LICENSE_INDICATOR_FAST_SCROLL
import com.biscphone.commons.helpers.NavigationIcon
import com.biscphone.commons.models.FAQItem
import com.biscphone.databinding.ActivityAboutBinding
import com.biscphone.extensions.config
import com.biscphone.helpers.BiscuitEasterEgg
import com.biscphone.helpers.TOASTED_BISCUIT_COLOR
import java.util.Calendar

class AboutActivity : SimpleActivity() {
    companion object {
        private const val TAPS_TO_SHATTER = 5
    }

    private val binding by viewBinding(ActivityAboutBinding::inflate)
    private var crackStage = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(binding.root)

        binding.apply {
            setupEdgeToEdge(padBottomSystem = listOf(aboutNestedScrollview))
            setupMaterialScrollListener(aboutNestedScrollview, aboutAppbar)

            aboutAppVersion.text = "v${BuildConfig.VERSION_NAME}"
            val year = Calendar.getInstance().get(Calendar.YEAR)
            aboutFooter.text = "BiscPhone • $year"

            aboutIconContainer.setOnClickListener { handleBiscuitTap() }
            aboutAppVersion.setOnClickListener { handleBiscuitTap() }

            aboutToastedThemeCard.setOnClickListener {
                val enable = !config.isToastedBiscuitThemeActive
                BiscuitEasterEgg.setToastedBiscuitTheme(this@AboutActivity, enable)
                aboutToastedThemeSwitch.isChecked = enable
                applyThemeColors()
            }

            aboutGuideHolder.setOnClickListener {
                startActivity(Intent(this@AboutActivity, TutorialActivity::class.java))
            }

            aboutFaqHolder.setOnClickListener {
                launchFAQ()
            }

            aboutLicensesHolder.setOnClickListener {
                launchLicenses()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        setupTopAppBar(binding.aboutAppbar, NavigationIcon.Arrow, topBarColor = getProperBackgroundColor())
        refreshBiscuitEasterEggState(animateReveal = false)
        applyThemeColors()
    }

    private fun applyThemeColors() {
        updateTextColors(binding.aboutHolder)
        val primary = getProperPrimaryColor()
        binding.aboutAppName.setTextColor(primary)
        binding.aboutAppVersion.background = BiscuitEasterEgg.createSoftPillDrawable(
            primaryColor = primary,
            cornerRadiusPx = 12f * resources.displayMetrics.density
        )
        binding.aboutAppVersion.setTextColor(primary)
        binding.aboutBiscuitBadge.setTextColor(TOASTED_BISCUIT_COLOR)
        binding.aboutToastedThemeSwitch.isChecked = config.isToastedBiscuitThemeActive
        binding.aboutAppIcon.setImageResource(
            if (config.isToastedBiscuitThemeActive) R.mipmap.ic_launcher_amber else R.mipmap.ic_launcher
        )
    }

    private fun handleBiscuitTap() {
        crackStage++
        val iconContainer = binding.aboutIconContainer

        if (crackStage < TAPS_TO_SHATTER) {
            // Progressive wobble + fracture overlay
            val tilt = if (crackStage % 2 == 0) 6f else -6f
            iconContainer.animate().cancel()
            iconContainer.animate()
                .rotation(tilt)
                .scaleX(0.92f)
                .scaleY(0.92f)
                .setDuration(60L)
                .withEndAction {
                    iconContainer.animate()
                        .rotation(0f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(140L)
                        .setInterpolator(OvershootInterpolator(2.0f))
                        .start()
                }
                .start()

            if (crackStage >= 3) {
                binding.aboutCrackOverlay.setImageResource(R.drawable.ic_biscuit_crack_2)
                binding.aboutCrackOverlay.animate().alpha(0.95f).setDuration(120L).start()
                performCrunchHaptic(strong = false, doubleSnap = true)
            } else {
                binding.aboutCrackOverlay.setImageResource(R.drawable.ic_biscuit_crack_1)
                binding.aboutCrackOverlay.animate().alpha(0.65f).setDuration(120L).start()
                performCrunchHaptic(strong = false, doubleSnap = false)
            }
        } else {
            // SHATTER! Scatter pastel biscuit crumbs across the AMOLED screen
            crackStage = 0
            performCrunchHaptic(strong = true, doubleSnap = false)

            val wasUnlockedBefore = config.isBiscuitBreakerUnlocked
            config.isBiscuitBreakerUnlocked = true
            config.biscuitsBrokenCount += 1

            // Compute icon center in CrumbBurstView coordinates
            val iconLoc = IntArray(2)
            val burstLoc = IntArray(2)
            iconContainer.getLocationInWindow(iconLoc)
            binding.aboutCoordinator.getLocationInWindow(burstLoc)
            val originX = (iconLoc[0] - burstLoc[0]) + iconContainer.width * 0.5f
            val originY = (iconLoc[1] - burstLoc[1]) + iconContainer.height * 0.5f
            binding.aboutCrumbBurst.burst(originX, originY)

            // Recoil pop & reset crack overlay for the next biscuit
            binding.aboutCrackOverlay.animate().alpha(0f).setDuration(200L).start()
            iconContainer.animate().cancel()
            iconContainer.animate()
                .scaleX(0.76f)
                .scaleY(0.76f)
                .setDuration(90L)
                .withEndAction {
                    iconContainer.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(260L)
                        .setInterpolator(OvershootInterpolator(2.2f))
                        .start()
                }
                .start()

            refreshBiscuitEasterEggState(animateReveal = !wasUnlockedBefore)
            if (!wasUnlockedBefore) {
                toast(R.string.biscuit_breaker_unlocked_toast)
            }
        }
    }

    private fun refreshBiscuitEasterEggState(animateReveal: Boolean) {
        val unlocked = config.isBiscuitBreakerUnlocked
        val broken = config.biscuitsBrokenCount

        binding.aboutBiscuitBadge.beVisibleIf(unlocked)
        if (unlocked) {
            val suffix = if (broken == 1) "1 biscuit broken" else "$broken biscuits broken"
            binding.aboutBiscuitBadge.text = "BiscuitBreaker Certified • $suffix"
            if (animateReveal) {
                binding.aboutBiscuitBadge.alpha = 0f
                binding.aboutBiscuitBadge.scaleX = 0.85f
                binding.aboutBiscuitBadge.scaleY = 0.85f
                binding.aboutBiscuitBadge.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(260L)
                    .setInterpolator(OvershootInterpolator(1.6f))
                    .start()
            }
        }

        if (unlocked) {
            val wasHidden = binding.aboutToastedThemeCard.visibility != android.view.View.VISIBLE
            binding.aboutToastedThemeCard.beVisible()
            binding.aboutToastedThemeSwitch.isChecked = config.isToastedBiscuitThemeActive
            if (animateReveal && wasHidden) {
                binding.aboutToastedThemeCard.alpha = 0f
                binding.aboutToastedThemeCard.translationY = 18f
                binding.aboutToastedThemeCard.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(260L)
                    .start()
            }
        } else {
            binding.aboutToastedThemeCard.beVisibleIf(false)
        }
    }

    private fun performCrunchHaptic(strong: Boolean, doubleSnap: Boolean) {
        try {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            } ?: return

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val effect = when {
                    strong -> VibrationEffect.createWaveform(
                        longArrayOf(0, 22, 28, 35, 22, 18),
                        intArrayOf(0, 180, 0, 255, 0, 120),
                        -1
                    )
                    doubleSnap -> VibrationEffect.createWaveform(
                        longArrayOf(0, 16, 26, 18),
                        intArrayOf(0, 130, 0, 160),
                        -1
                    )
                    else -> VibrationEffect.createOneShot(14, 95)
                }
                vibrator.vibrate(effect)
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(if (strong) 45L else 15L)
            }
        } catch (_: Throwable) {
        }
    }

    private fun launchFAQ() {
        val faqItems = arrayListOf(
            FAQItem(R.string.faq_1_title, R.string.faq_1_text),
            FAQItem(R.string.faq_2_title, R.string.faq_2_text),
            FAQItem(R.string.faq_3_title, R.string.faq_3_text),
            FAQItem(R.string.faq_9_title_commons, R.string.faq_9_text_commons)
        )

        Intent(applicationContext, FAQActivity::class.java).apply {
            putExtra(APP_ICON_IDS, getAppIconIDs())
            putExtra(APP_LAUNCHER_NAME, getAppLauncherName())
            putExtra(APP_FAQ, faqItems)
            startActivity(this)
        }
    }

    private fun launchLicenses() {
        val licenses = LICENSE_GLIDE or LICENSE_INDICATOR_FAST_SCROLL or LICENSE_AUTOFITTEXTVIEW
        Intent(applicationContext, LicenseActivity::class.java).apply {
            putExtra(APP_ICON_IDS, getAppIconIDs())
            putExtra(APP_LAUNCHER_NAME, getAppLauncherName())
            putExtra(APP_LICENSES, licenses)
            startActivity(this)
        }
    }
}
