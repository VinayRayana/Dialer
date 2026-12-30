package com.biscphone.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import kotlin.math.abs

/**
 * Interactive soft ambient screen wash anchored to the bottom of the incoming call screen.
 * Reacts smoothly in real time as the user slides toward Accept (+1f) or Decline (-1f).
 */
class IncomingDragGlowView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var acceptColor: Int = 0xFF67D5A4.toInt()
    private var declineColor: Int = 0xFFFF8A96.toInt()
    private var dragProgress: Float = 0f

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var lastColor = 0
    private var lastCenterX = -1f
    private var lastWidth = 0
    private var lastHeight = 0

    fun setColors(accept: Int, decline: Int) {
        acceptColor = accept
        declineColor = decline
        lastColor = 0
        invalidate()
    }

    /**
     * @param progress -1f (full decline) .. 0f (neutral) .. +1f (full accept)
     */
    fun setDragProgress(progress: Float) {
        val clamped = progress.coerceIn(-1f, 1f)
        if (abs(clamped - dragProgress) < 0.004f) return
        dragProgress = clamped
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val strength = abs(dragProgress)
        if (strength < 0.01f || width <= 0 || height <= 0) return

        val baseColor = if (dragProgress > 0f) acceptColor else declineColor
        val centerX = width * (0.5f + dragProgress * 0.28f)
        val centerY = height * 0.92f
        val radius = width * 0.78f

        if (baseColor != lastColor || abs(centerX - lastCenterX) > 4f || width != lastWidth || height != lastHeight) {
            val r = Color.red(baseColor)
            val g = Color.green(baseColor)
            val b = Color.blue(baseColor)
            glowPaint.shader = RadialGradient(
                centerX,
                centerY,
                radius,
                intArrayOf(
                    Color.argb(135, r, g, b),
                    Color.argb(56, r, g, b),
                    Color.argb(0, r, g, b)
                ),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP
            )
            lastColor = baseColor
            lastCenterX = centerX
            lastWidth = width
            lastHeight = height
        }

        glowPaint.alpha = (strength * 255f).toInt().coerceIn(0, 255)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), glowPaint)
    }
}
