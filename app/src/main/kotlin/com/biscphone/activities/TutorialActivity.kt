package com.biscphone.activities

import android.os.Bundle
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import com.biscphone.R
import com.biscphone.commons.extensions.applyColorFilter
import com.biscphone.commons.extensions.beGone
import com.biscphone.commons.extensions.beVisible
import com.biscphone.commons.extensions.getContrastColor
import com.biscphone.commons.extensions.getProperBackgroundColor
import com.biscphone.commons.extensions.getProperPrimaryColor
import com.biscphone.commons.extensions.getProperTextColor
import com.biscphone.commons.extensions.updateTextColors
import com.biscphone.commons.extensions.viewBinding
import com.biscphone.databinding.ActivityTutorialBinding
import com.biscphone.extensions.config
import com.biscphone.helpers.BiscuitEasterEgg
import com.biscphone.helpers.TOASTED_BISCUIT_COLOR

class TutorialActivity : SimpleActivity() {
    companion object {
        const val EXTRA_IS_FIRST_LAUNCH = "extra_is_first_launch"
    }

    private val binding by viewBinding(ActivityTutorialBinding::inflate)
    private var isFirstLaunch = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(binding.root)

        isFirstLaunch = intent.getBooleanExtra(EXTRA_IS_FIRST_LAUNCH, false)
        config.hasSeenTutorial = true

        setupEdgeToEdge(
            padTopSystem = listOf(binding.tutorialTopBar),
            padBottomSystem = listOf(binding.tutorialBottomBar)
        )

        binding.apply {
            if (isFirstLaunch) {
                tutorialBackBtn.beGone()
                tutorialSkipBtn.beVisible()
                tutorialCtaButton.text = getString(R.string.tutorial_get_started)
            } else {
                tutorialBackBtn.beVisible()
                tutorialSkipBtn.beGone()
                tutorialCtaButton.text = getString(R.string.tutorial_done)
            }

            tutorialBackBtn.setOnClickListener { finish() }
            tutorialSkipBtn.setOnClickListener { finish() }
            tutorialCtaButton.setOnClickListener { btn ->
                btn.animate().cancel()
                btn.animate()
                    .scaleX(0.96f)
                    .scaleY(0.96f)
                    .setDuration(70L)
                    .withEndAction {
                        finish()
                    }
                    .start()
            }
        }

        applyThemeStyling()
        animateEntrance()
    }

    private fun applyThemeStyling() = binding.apply {
        val bgColor = getProperBackgroundColor()
        val textColor = getProperTextColor()
        val primaryColor = getProperPrimaryColor()
        val density = resources.displayMetrics.density
        val iconCornerPx = 14f * density

        tutorialRoot.setBackgroundColor(bgColor)
        updateTextColors(tutorialRoot)

        tutorialBackBtn.applyColorFilter(textColor)
        tutorialAppIcon.setImageResource(
            if (config.isToastedBiscuitThemeActive) R.mipmap.ic_launcher_amber else R.mipmap.ic_launcher
        )
        tutorialTitle.setTextColor(textColor)

        val mintOrPrimary = primaryColor
        val skyColor = getColor(R.color.pastel_blue)
        val lavenderColor = getColor(R.color.pastel_lavender)
        val coralColor = getColor(R.color.pastel_coral)

        styleFeatureIcon(tutorialIconSwipe, mintOrPrimary, iconCornerPx)
        styleFeatureIcon(tutorialIconCall, skyColor, iconCornerPx)
        styleFeatureIcon(tutorialIconFilter, lavenderColor, iconCornerPx)
        styleFeatureIcon(tutorialIconStyle, coralColor, iconCornerPx)

        // Mini swipe direction chips
        val chipRadiusPx = 10f * density
        tutorialChipSwipeCall.background = BiscuitEasterEgg.createSoftPillDrawable(mintOrPrimary, chipRadiusPx)
        tutorialChipSwipeCall.setTextColor(mintOrPrimary)
        tutorialChipSwipeSms.background = BiscuitEasterEgg.createSoftPillDrawable(skyColor, chipRadiusPx)
        tutorialChipSwipeSms.setTextColor(skyColor)

        // Subtle toasted biscuit clue tint
        tutorialClueIcon.applyColorFilter(TOASTED_BISCUIT_COLOR)
        tutorialClueText.setTextColor(TOASTED_BISCUIT_COLOR)

        // Glossy pill CTA button
        tutorialCtaButton.background = BiscuitEasterEgg.createAccentGradientDrawable(
            primaryColor = primaryColor,
            cornerRadiusPx = 26f * density,
            isOval = false
        )
        tutorialCtaButton.setTextColor(primaryColor.getContrastColor())
    }

    private fun styleFeatureIcon(iconView: ImageView, accentColor: Int, cornerRadiusPx: Float) {
        iconView.background = BiscuitEasterEgg.createSoftPillDrawable(accentColor, cornerRadiusPx)
        iconView.applyColorFilter(accentColor)
    }

    private fun animateEntrance() = binding.apply {
        val views = listOf<View>(
            tutorialHero,
            tutorialCardSwipe,
            tutorialCardCall,
            tutorialCardFilter,
            tutorialCardStyle,
            tutorialEasterEggClue
        )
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
