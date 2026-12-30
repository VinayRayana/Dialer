package com.biscphone.activities

import android.content.Intent
import android.os.Bundle
import com.biscphone.BuildConfig
import com.biscphone.R
import com.biscphone.commons.activities.FAQActivity
import com.biscphone.commons.activities.LicenseActivity
import com.biscphone.commons.extensions.getProperBackgroundColor
import com.biscphone.commons.extensions.getProperPrimaryColor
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
import java.util.Calendar

class AboutActivity : SimpleActivity() {
    private val binding by viewBinding(ActivityAboutBinding::inflate)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(binding.root)

        binding.apply {
            setupEdgeToEdge(padBottomSystem = listOf(aboutNestedScrollview))
            setupMaterialScrollListener(aboutNestedScrollview, aboutAppbar)

            aboutAppVersion.text = "v${BuildConfig.VERSION_NAME}"
            val year = Calendar.getInstance().get(Calendar.YEAR)
            aboutFooter.text = "BiscPhone • $year"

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
        updateTextColors(binding.aboutHolder)
        binding.aboutAppName.setTextColor(getProperPrimaryColor())
        binding.aboutAppVersion.setTextColor(getColor(R.color.pastel_mint_light))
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
