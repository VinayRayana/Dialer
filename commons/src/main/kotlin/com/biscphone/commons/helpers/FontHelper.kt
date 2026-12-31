package com.biscphone.commons.helpers

import android.content.Context
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import com.biscphone.commons.R
import com.biscphone.commons.extensions.baseConfig
import com.biscphone.commons.extensions.ensureFontPresentLocally
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream

/**
 * Helper for loading and caching custom fonts.
 */
object FontHelper {
    const val MAX_FONT_FILE_BYTES = 15 * 1024 * 1024 // 15 MB cap

    private var cachedTypeface: Typeface? = null
    private var cachedFontType: Int = -1
    private var cachedFontFileName: String = ""

    fun sanitizeFontFileName(rawName: String): String? {
        val baseName = rawName
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .trim()
        if (baseName.isEmpty() || baseName.length > 128) return null
        if (baseName == "." || baseName == ".." || baseName.contains("..")) return null
        if (baseName.any { it == '/' || it == '\\' || it == '\u0000' || it.isISOControl() }) return null
        val lower = baseName.lowercase()
        if (!lower.endsWith(".ttf") && !lower.endsWith(".otf")) return null
        return baseName
    }

    fun resolveSafeFontFile(context: Context, fileName: String): File? {
        val safeName = sanitizeFontFileName(fileName) ?: return null
        return try {
            val fontsDir = getFontsDir(context).canonicalFile
            val candidate = File(fontsDir, safeName).canonicalFile
            if (candidate.parentFile == fontsDir) candidate else null
        } catch (_: Exception) {
            null
        }
    }

    fun readBoundedBytes(input: InputStream, maxBytes: Int = MAX_FONT_FILE_BYTES): ByteArray? {
        val buffer = ByteArray(8192)
        val out = ByteArrayOutputStream()
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read == -1) break
            total += read
            if (total > maxBytes) return null
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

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
        val safeName = sanitizeFontFileName(fileName) ?: return loadBundledBiscFont(context)
        val fontFile = resolveSafeFontFile(context, safeName) ?: return loadBundledBiscFont(context)
        if (!fontFile.exists()) {
            context.ensureFontPresentLocally(safeName)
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
        if (fontData.isEmpty() || fontData.size > MAX_FONT_FILE_BYTES) return false
        return try {
            val fontFile = resolveSafeFontFile(context, fileName) ?: return false
            fontFile.writeBytes(fontData)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun getFontData(context: Context, fileName: String): ByteArray? {
        return try {
            val fontFile = resolveSafeFontFile(context, fileName) ?: return null
            if (fontFile.exists()) fontFile.readBytes() else null
        } catch (_: Exception) {
            null
        }
    }

    fun deleteFont(context: Context, fileName: String): Boolean {
        return try {
            val fontFile = resolveSafeFontFile(context, fileName) ?: return false
            if (fontFile.exists()) fontFile.delete() else true
        } catch (_: Exception) {
            false
        }
    }
}
