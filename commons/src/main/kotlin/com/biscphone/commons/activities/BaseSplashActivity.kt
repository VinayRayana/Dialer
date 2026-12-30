package com.biscphone.commons.activities

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.biscphone.commons.R
import com.biscphone.commons.extensions.baseConfig
import com.biscphone.commons.extensions.isAutoTheme
import com.biscphone.commons.extensions.isSystemInDarkMode
import com.biscphone.commons.extensions.syncGlobalConfig

abstract class BaseSplashActivity : AppCompatActivity() {
    abstract fun initActivity()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        syncGlobalConfig {
            baseConfig.apply {
                if (isAutoTheme()) {
                    val isUsingSystemDarkTheme = isSystemInDarkMode()
                    textColor = resources.getColor(if (isUsingSystemDarkTheme) R.color.theme_dark_text_color else R.color.theme_light_text_color)
                    backgroundColor =
                        resources.getColor(if (isUsingSystemDarkTheme) R.color.theme_dark_background_color else R.color.theme_light_background_color)
                }
            }

            initActivity()
        }
    }
}
