package com.biscphone.commons

import android.app.Application
import androidx.lifecycle.ProcessLifecycleOwner
import com.biscphone.commons.extensions.appLockManager
import com.biscphone.commons.extensions.checkUseEnglish

open class BiscBaseApp : Application() {

    open val isAppLockFeatureAvailable = false

    override fun onCreate() {
        super.onCreate()
        checkUseEnglish()
        setupAppLockManager()
    }

    private fun setupAppLockManager() {
        if (isAppLockFeatureAvailable) {
            ProcessLifecycleOwner.get().lifecycle.addObserver(appLockManager)
        }
    }
}
