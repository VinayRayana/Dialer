package com.biscphone.commons.compose.extensions

import android.content.Context
import com.biscphone.commons.helpers.BaseConfig

val Context.config: BaseConfig get() = BaseConfig.newInstance(applicationContext)
