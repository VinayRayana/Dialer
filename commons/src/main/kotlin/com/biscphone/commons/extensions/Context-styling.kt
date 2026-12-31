package com.biscphone.commons.extensions

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED
import android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.view.ViewGroup
import androidx.loader.content.CursorLoader
import com.google.android.material.color.MaterialColors
import com.biscphone.commons.R
import com.biscphone.commons.helpers.DARK_GREY
import com.biscphone.commons.helpers.FONT_TYPE_CUSTOM
import com.biscphone.commons.helpers.FONT_TYPE_SYSTEM_DEFAULT
import com.biscphone.commons.helpers.FontHelper
import com.biscphone.commons.helpers.MyContentProvider
import com.biscphone.commons.helpers.MyContentProvider.GLOBAL_THEME_SYSTEM
import com.biscphone.commons.helpers.appIconColorStrings
import com.biscphone.commons.helpers.ensureBackgroundThread
import com.biscphone.commons.helpers.isSPlus
import com.biscphone.commons.models.GlobalConfig
import com.biscphone.commons.models.isGlobalThemingEnabled
import com.biscphone.commons.views.MyAppCompatCheckbox
import com.biscphone.commons.views.MyAppCompatSpinner
import com.biscphone.commons.views.MyAutoCompleteTextView
import com.biscphone.commons.views.MyButton
import com.biscphone.commons.views.MyCompatRadioButton
import com.biscphone.commons.views.MyEditText
import com.biscphone.commons.views.MyFloatingActionButton
import com.biscphone.commons.views.MyMaterialSwitch
import com.biscphone.commons.views.MySeekBar
import com.biscphone.commons.views.MyTextInputLayout
import com.biscphone.commons.views.MyTextView
import java.io.File

fun Context.isDynamicTheme() = isSPlus() && baseConfig.isSystemThemeEnabled

fun Context.isBlackAndWhiteTheme(): Boolean {
    return baseConfig.textColor == Color.WHITE
            && baseConfig.primaryColor == Color.BLACK
            && baseConfig.backgroundColor == Color.BLACK
}

fun Context.isWhiteTheme(): Boolean {
    return baseConfig.textColor == DARK_GREY
            && baseConfig.primaryColor == Color.WHITE
            && baseConfig.backgroundColor == Color.WHITE
}

fun Context.isSystemInDarkMode() = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_YES != 0

fun Context.isAutoTheme() = !isSPlus() && baseConfig.isSystemThemeEnabled

fun Context.getProperTextColor() = when {
    isDynamicTheme() -> resources.getColor(R.color.you_neutral_text_color, theme)
    else -> baseConfig.textColor
}

fun Context.getProperBackgroundColor() = when {
    isDynamicTheme() -> resources.getColor(R.color.you_background_color, theme)
    else -> baseConfig.backgroundColor
}

fun Context.getProperPrimaryColor() = when {
    isDynamicTheme() -> resources.getColor(R.color.you_primary_color, theme)
    isWhiteTheme() || isBlackAndWhiteTheme() -> baseConfig.accentColor
    else -> baseConfig.primaryColor
}

fun Context.getProperStatusBarColor() = when {
    isDynamicTheme() -> resources.getColor(R.color.you_status_bar_color, theme)
    else -> getProperBackgroundColor()
}

// get the color of the status bar with material activity, if the layout is scrolled down a bit
fun Context.getColoredMaterialStatusBarColor(): Int {
    return when {
        isDynamicTheme() -> resources.getColor(R.color.you_status_bar_color, theme)
        else -> getProperPrimaryColor()
    }
}

fun Context.updateTextColors(viewGroup: ViewGroup) {
    val textColor = when {
        isDynamicTheme() -> getProperTextColor()
        else -> baseConfig.textColor
    }

    val backgroundColor = baseConfig.backgroundColor
    val accentColor = when {
        isWhiteTheme() || isBlackAndWhiteTheme() -> baseConfig.accentColor
        else -> getProperPrimaryColor()
    }

    val cnt = viewGroup.childCount
    (0 until cnt).map { viewGroup.getChildAt(it) }.forEach {
        when (it) {
            is MyTextView -> it.setColors(textColor, accentColor, backgroundColor)
            is MyAppCompatSpinner -> it.setColors(textColor, accentColor, backgroundColor)
            is MyCompatRadioButton -> it.setColors(textColor, accentColor, backgroundColor)
            is MyAppCompatCheckbox -> it.setColors(textColor, accentColor, backgroundColor)
            is MyMaterialSwitch -> it.setColors(textColor, accentColor, backgroundColor)
            is MyEditText -> it.setColors(textColor, accentColor, backgroundColor)
            is MyAutoCompleteTextView -> it.setColors(textColor, accentColor, backgroundColor)
            is MyFloatingActionButton -> it.setColors(textColor, accentColor, backgroundColor)
            is MySeekBar -> it.setColors(textColor, accentColor, backgroundColor)
            is MyButton -> it.setColors(textColor, accentColor, backgroundColor)
            is MyTextInputLayout -> it.setColors(textColor, accentColor, backgroundColor)
            is ViewGroup -> updateTextColors(it)
        }
    }
}

fun Context.getTimePickerDialogTheme() = when {
    isDynamicTheme() -> if (isSystemInDarkMode()) {
        R.style.MyTimePickerMaterialTheme_Dark
    } else {
        R.style.MyDateTimePickerMaterialTheme
    }

    baseConfig.backgroundColor.getContrastColor() == Color.WHITE -> R.style.MyDialogTheme_Dark
    else -> R.style.MyDialogTheme
}

fun Context.getDatePickerDialogTheme() = when {
    isDynamicTheme() -> R.style.MyDateTimePickerMaterialTheme
    baseConfig.backgroundColor.getContrastColor() == Color.WHITE -> R.style.MyDialogTheme_Dark
    else -> R.style.MyDialogTheme
}

fun Context.getPopupMenuTheme(): Int {
    return if (isDynamicTheme()) {
        if (isSystemInDarkMode()) {
            R.style.AppTheme_YouPopupMenuStyle
        } else {
            R.style.AppTheme_YouPopupMenuStyle_Light
        }
    } else if (isWhiteTheme()) {
        R.style.AppTheme_PopupMenuLightStyle
    } else {
        R.style.AppTheme_PopupMenuDarkStyle
    }
}

fun Context.syncGlobalConfig(callback: (() -> Unit)? = null) {
    if (canAccessGlobalConfig()) {
        withGlobalConfig {
            if (it != null) {
                baseConfig.apply {
                    showCheckmarksOnSwitches = it.showCheckmarksOnSwitches
                    if (it.isGlobalThemingEnabled()) {
                        isGlobalThemeEnabled = true
                        isSystemThemeEnabled = it.themeType == GLOBAL_THEME_SYSTEM
                        textColor = it.textColor
                        backgroundColor = it.backgroundColor
                        primaryColor = it.primaryColor
                        accentColor = it.accentColor

                        if (it.fontType >= 0 && (fontType != it.fontType || fontName != it.fontName)) {
                            if (it.fontType != FONT_TYPE_CUSTOM || ensureFontPresentLocally(it.fontName)) {
                                fontType = it.fontType
                                fontName = it.fontName
                            }
                            FontHelper.clearCache()
                        }

                        if (baseConfig.appIconColor != it.appIconColor) {
                            baseConfig.appIconColor = it.appIconColor
                            checkAppIconColor()
                        }
                    }
                }
            }

            validateFontSettings()
            callback?.invoke()
        }
    } else {
        baseConfig.isGlobalThemeEnabled = false
        baseConfig.showCheckmarksOnSwitches = false
        validateFontSettings()
        callback?.invoke()
    }
}

private fun Context.validateFontSettings() {
    if (baseConfig.fontType == FONT_TYPE_CUSTOM) {
        val fontFile = FontHelper.resolveSafeFontFile(this, baseConfig.fontName)
        if (fontFile == null || !fontFile.exists()) {
            baseConfig.fontType = com.biscphone.commons.helpers.FONT_TYPE_BISCPHONE
            baseConfig.fontName = ""
            FontHelper.clearCache()
        }
    }
}

fun Context.withGlobalConfig(callback: (globalConfig: GlobalConfig?) -> Unit) {
    val authority = MyContentProvider.MY_CONTENT_URI.authority.orEmpty()
    if (!isThankYouInstalled() || !isTrustedProviderAuthority(authority)) {
        callback(null)
    } else {
        val cursorLoader = getMyContentProviderCursorLoader()
        ensureBackgroundThread {
            callback(getGlobalConfig(cursorLoader))
        }
    }
}

fun Context.getGlobalConfig(cursorLoader: CursorLoader): GlobalConfig? {
    val authority = MyContentProvider.MY_CONTENT_URI.authority.orEmpty()
    if (!isTrustedProviderAuthority(authority)) return null
    val cursor = cursorLoader.loadInBackground()
    cursor?.use {
        if (cursor.moveToFirst()) {
            try {
                return GlobalConfig(
                    themeType = cursor.getIntValue(MyContentProvider.COL_THEME_TYPE),
                    textColor = cursor.getIntValue(MyContentProvider.COL_TEXT_COLOR),
                    backgroundColor = cursor.getIntValue(MyContentProvider.COL_BACKGROUND_COLOR),
                    primaryColor = cursor.getIntValue(MyContentProvider.COL_PRIMARY_COLOR),
                    accentColor = cursor.getIntValue(MyContentProvider.COL_ACCENT_COLOR),
                    appIconColor = cursor.getIntValue(MyContentProvider.COL_APP_ICON_COLOR),
                    showCheckmarksOnSwitches = cursor.getIntValue(MyContentProvider.COL_SHOW_CHECKMARKS_ON_SWITCHES) != 0,
                    lastUpdatedTS = cursor.getIntValue(MyContentProvider.COL_LAST_UPDATED_TS),
                    fontType = cursor.getIntValueOr(MyContentProvider.COL_FONT_TYPE, -1),
                    fontName = cursor.getStringValueOr(MyContentProvider.COL_FONT_NAME, "")
                )
            } catch (_: Exception) {
            }
        }
    }
    return null
}

fun Context.ensureFontPresentLocally(fontName: String): Boolean {
    val safeName = FontHelper.sanitizeFontFileName(fontName) ?: return false
    val localFile = FontHelper.resolveSafeFontFile(this, safeName) ?: return false
    if (localFile.exists()) return true

    val authority = MyContentProvider.FONTS_URI.authority.orEmpty()
    if (!isTrustedProviderAuthority(authority)) return false

    val fontUri = MyContentProvider.FONTS_URI.buildUpon()
        .appendPath(safeName)
        .build()

    return try {
        val bytes = contentResolver.openInputStream(fontUri)?.use { input ->
            FontHelper.readBoundedBytes(input)
        } ?: return false
        localFile.writeBytes(bytes)
        true
    } catch (_: Exception) {
        false
    }
}

fun Context.checkAppIconColor() {
    val appId = baseConfig.appId
    if (appId.isEmpty()) return

    val colors = getAppIconColors()
    val targetIndex = colors.indexOf(baseConfig.appIconColor).takeIf { it >= 0 }
        ?: appIconColorStrings.indexOf(".Green").coerceAtLeast(0)
    val targetColor = colors.getOrNull(targetIndex) ?: return

    if (baseConfig.lastIconColor != targetColor || !isAnyLauncherAliasEnabled(appId)) {
        // Always enable the target launcher alias FIRST so the app never ends up with zero launcher entries
        toggleAppIconColor(appId, targetIndex, targetColor, true)
        colors.forEachIndexed { index, color ->
            if (index != targetIndex) {
                toggleAppIconColor(appId, index, color, false)
            }
        }
        baseConfig.appIconColor = targetColor
    }
}

fun Context.isAnyLauncherAliasEnabled(appId: String = baseConfig.appId): Boolean {
    if (appId.isEmpty()) return true
    val basePkg = appId.removeSuffix(".debug")
    return appIconColorStrings.any { suffix ->
        val state = packageManager.getComponentEnabledSetting(
            ComponentName(appId, "$basePkg.activities.SplashActivity$suffix")
        )
        state == COMPONENT_ENABLED_STATE_ENABLED ||
            (state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && suffix == ".Green")
    }
}

fun Context.toggleAppIconColor(appId: String, colorIndex: Int, color: Int, enable: Boolean) {
    val className = "${appId.removeSuffix(".debug")}.activities.SplashActivity${appIconColorStrings[colorIndex]}"
    val state = if (enable) COMPONENT_ENABLED_STATE_ENABLED else COMPONENT_ENABLED_STATE_DISABLED
    try {
        packageManager.setComponentEnabledSetting(ComponentName(appId, className), state, PackageManager.DONT_KILL_APP)
        if (enable) {
            baseConfig.lastIconColor = color
        }
    } catch (e: Exception) {
        showErrorToast(e)
    }
}

fun Context.getAppIconColors() = resources.getIntArray(R.array.md_app_icon_colors).toCollection(ArrayList())

@SuppressLint("NewApi")
fun Context.getBottomNavigationBackgroundColor(): Int {
    val baseColor = baseConfig.backgroundColor
    val bottomColor = when {
        isDynamicTheme() -> resources.getColor(R.color.you_status_bar_color, theme)
        baseColor == Color.WHITE -> resources.getColor(R.color.bottom_tabs_light_background)
        else -> baseConfig.backgroundColor.lightenColor(4)
    }
    return bottomColor
}

fun Context.getDialogBackgroundColor(): Int {
    return when {
        isDynamicTheme() -> MaterialColors.getColor(
            this, com.google.android.material.R.attr.colorSurfaceContainerHigh, Color.TRANSPARENT
        )

        else -> baseConfig.backgroundColor
    }
}