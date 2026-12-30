package com.biscphone.commons.extensions

import android.content.Context
import com.biscphone.commons.models.FileDirItem

fun FileDirItem.isRecycleBinPath(context: Context): Boolean {
    return path.startsWith(context.recycleBinPath)
}
