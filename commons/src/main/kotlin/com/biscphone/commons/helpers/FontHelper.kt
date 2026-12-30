package com.biscphone.commons.helpers

import android.content.Context
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import com.biscphone.commons.R
import com.biscphone.commons.extensions.baseConfig
import com.biscphone.commons.extensions.ensureFontPresentLocally
import java.io.File

/**
 * Helper for loading and caching custom fonts.
 */
object FontHelper {
    private var cachedTypeface: Typeface? = null
    private var cachedFontType: Int = -1
    private var cachedFontFileName: String = ""

    fun getTypeface(
        context: Context,
        fontType: Int = context.baseConfig.fontType,
        fontFileName: String = context.baseConfig.fontName
    ): Typeface {
        if (fontType == cachedFontType && fontFileName == cachedFontFileName && cachedTypeface != null) {
            return cachedTypeface!!
        }

        cachedFontType = fontType
        cachedFontFileName = fontFileName
        cachedTypeface = when (fontType) {
            FONT_TYPE_BISCPHONE -> loadBundledBiscFont(context)
            FONT_TYPE_SYSTEM_DEFAULT -> Typeface.DEFAULT
            FONT_TYPE_MONOSPACE -> Typeface.MONOSPACE
            FONT_TYPE_CUSTOM -> loadCustomFont(context, fontFileName)
            else -> loadBundledBiscFont(context)
        }
        return cachedTypeface!!
    }

    fun getFontDisplayName(
        context: Context,
        fontType: Int = context.baseConfig.fontType,
        fontFileName: String = context.baseConfig.fontName
    ): String {
        return when (fontType) {
            FONT_TYPE_SYSTEM_DEFAULT -> context.getString(R.string.system_default)
            FONT_TYPE_MONOSPACE -> context.getString(R.string.font_monospace)
            FONT_TYPE_CUSTOM -> fontFileName.ifEmpty { context.getString(R.string.select_font_file) }
            else -> context.getString(R.string.font_space_grotesk)
        }
    }

    private fun loadBundledBiscFont(context: Context): Typeface {
        return try {
            ResourcesCompat.getFont(context, R.font.bisc_font) ?: Typeface.DEFAULT
        } catch (_: Exception) {
            Typeface.DEFAULT
        }
    }

    private fun loadCustomFont(context: Context, fileName: String): Typeface {
        if (fileName.isEmpty()) return loadBundledBiscFont(context)
        val fontFile = File(getFontsDir(context), fileName)
        if (!fontFile.exists()) {
            context.ensureFontPresentLocally(fileName)
        }

        return try {
            if (fontFile.exists()) Typeface.createFromFile(fontFile) else loadBundledBiscFont(context)
        } catch (_: Exception) {
            loadBundledBiscFont(context)
        }
    }

    fun clearCache() {
        cachedTypeface = null
        cachedFontType = -1
        cachedFontFileName = ""
    }

    fun getFontsDir(context: Context): File {
        return File(context.filesDir, "fonts").apply {
            if (!exists()) mkdirs()
        }
    }

    fun saveFontData(context: Context, fontData: ByteArray, fileName: String): Boolean {
        return try {
            val fontFile = File(getFontsDir(context), fileName)
            fontFile.writeBytes(fontData)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun getFontData(context: Context, fileName: String): ByteArray? {
        if (fileName.isEmpty()) {
            return null
        }

        return try {
            val fontFile = File(getFontsDir(context), fileName)
            if (fontFile.exists()) fontFile.readBytes() else null
        } catch (_: Exception) {
            null
        }
    }

    fun deleteFont(context: Context, fileName: String): Boolean {
        return try {
            val fontFile = File(getFontsDir(context), fileName)
            if (fontFile.exists()) fontFile.delete() else true
        } catch (_: Exception) {
            false
        }
    }
}
