package com.biscphone

import android.graphics.Color
import com.biscphone.commons.BiscBaseApp
import com.biscphone.commons.extensions.baseConfig
import com.biscphone.commons.extensions.getSharedPrefs

class BiscPhoneApp : BiscBaseApp() {
    override fun onCreate() {
        super.onCreate()
        migrateToAmoledBlackIfDefault()
    }

    private fun migrateToAmoledBlackIfDefault() {
        val prefs = getSharedPrefs()
        if (!prefs.getBoolean("migrated_amoled_black_v1", false)) {
            val currentBg = baseConfig.backgroundColor
            val oldDefaults = setOf(
                0xFF0B0D12.toInt(),
                0xFF121212.toInt(),
                0xFF212121.toInt(),
                0xFF242424.toInt(),
                0xFF333333.toInt()
            )
            if (currentBg in oldDefaults) {
                baseConfig.backgroundColor = Color.BLACK
            }
            prefs.edit().putBoolean("migrated_amoled_black_v1", true).apply()
        }
    }
}
