package com.biscphone.helpers

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.biscphone.R
import com.biscphone.commons.extensions.adjustAlpha
import com.biscphone.commons.extensions.checkAppIconColor
import com.biscphone.commons.extensions.darkenColor
import com.biscphone.extensions.config

object BiscuitEasterEgg {
    const val TOASTED_BISCUIT_TEXT_COLOR = 0xFFFAF0E2.toInt()

    private val secretTriggers = setOf(
        "biscuit",
        "biscuits",
        "biscuitbreaker",
        "biscuit breaker",
        "biscphone"
    )

    private val searchLines = listOf(
        "No contacts here — only crumbs left behind.",
        "BiscuitBreaker was here. Zero crumbs survived.",
        "Nothing found. Time to crack another biscuit?",
        "The crumb trail ends here."
    )

    private var lineIndex = 0

    fun isBiscuitQuery(query: String?): Boolean {
        val cleaned = query?.trim()?.lowercase()?.replace(Regex("\\s+"), " ") ?: return false
        return cleaned in secretTriggers
    }

    fun nextSearchMessage(): String {
        val message = searchLines[lineIndex % searchLines.size]
        lineIndex++
        return message
    }

    fun applySearchPlaceholder(context: Context, textView: TextView, query: String?, defaultText: String, defaultColor: Int) {
        if (isBiscuitQuery(query)) {
            textView.text = nextSearchMessage()
            textView.setTextColor(TOASTED_BISCUIT_COLOR)
            val icon = ContextCompat.getDrawable(context, R.drawable.ic_biscuit_cracked_vector)?.mutate()
            icon?.setTint(TOASTED_BISCUIT_COLOR)
            val sizePx = (34 * context.resources.displayMetrics.density).toInt()
            icon?.setBounds(0, 0, sizePx, sizePx)
            textView.setCompoundDrawablesRelative(null, icon, null, null)
            textView.compoundDrawablePadding = (10 * context.resources.displayMetrics.density).toInt()
        } else {
            textView.text = defaultText
            textView.setTextColor(defaultColor)
            textView.setCompoundDrawablesRelative(null, null, null, null)
            textView.compoundDrawablePadding = 0
        }
    }

    fun setToastedBiscuitTheme(context: Context, enabled: Boolean) {
        val cfg = context.config
        if (enabled) {
            if (!cfg.isToastedBiscuitThemeActive) {
                cfg.preBiscuitPrimaryColor = cfg.primaryColor
                cfg.preBiscuitTextColor = cfg.textColor
            }
            cfg.isSystemThemeEnabled = false
            cfg.backgroundColor = Color.BLACK
            cfg.textColor = TOASTED_BISCUIT_TEXT_COLOR
            cfg.primaryColor = TOASTED_BISCUIT_COLOR
            cfg.accentColor = TOASTED_BISCUIT_COLOR
            cfg.appIconColor = context.getColor(com.biscphone.commons.R.color.md_amber_700)
            cfg.isToastedBiscuitThemeActive = true
        } else {
            val restorePrimary = cfg.preBiscuitPrimaryColor.takeIf { it != 0 && it != TOASTED_BISCUIT_COLOR }
                ?: context.getColor(R.color.pastel_mint)
            val restoreText = cfg.preBiscuitTextColor.takeIf { it != 0 && it != TOASTED_BISCUIT_COLOR }
                ?: 0xFFF2F4F8.toInt()
            cfg.textColor = restoreText
            cfg.primaryColor = restorePrimary
            cfg.accentColor = restorePrimary
            cfg.appIconColor = context.getColor(com.biscphone.commons.R.color.md_green_900)
            cfg.isToastedBiscuitThemeActive = false
        }
        if (cfg.appId.isEmpty()) {
            cfg.appId = context.packageName
        }
        context.checkAppIconColor()
    }

    /**
     * Creates a glossy vertical gradient pill/oval drawable tinted to the active theme's primary accent
     * (works seamlessly for Default Pastel Mint, Secret Toasted Biscuit, and any Custom accent color).
     */
    fun createAccentGradientDrawable(
        primaryColor: Int,
        cornerRadiusPx: Float = 0f,
        isOval: Boolean = false
    ): Drawable {
        val shape = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(primaryColor, primaryColor.darkenColor(4))
        ).apply {
            if (isOval) {
                this.shape = GradientDrawable.OVAL
            } else {
                this.shape = GradientDrawable.RECTANGLE
                this.cornerRadius = cornerRadiusPx
            }
        }
        return RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), shape, null)
    }

    fun createSoftPillDrawable(primaryColor: Int, cornerRadiusPx: Float): Drawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = cornerRadiusPx
            setColor(primaryColor.adjustAlpha(0.18f))
        }
    }
}
