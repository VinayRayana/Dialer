package com.biscphone.views

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/**
 * Renders 3 staggered concentric pulsing ambient ripples behind the caller avatar while ringing.
 * Zero allocations in onDraw for smooth 120Hz rendering.
 */
class RingingHaloView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var haloColor: Int = 0xFF67D5A4.toInt()
    private var phase: Float = 0f
    private var animator: ValueAnimator? = null

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * resources.displayMetrics.density
    }

    fun setHaloColor(color: Int) {
        haloColor = color
        invalidate()
    }

    fun startPulsing() {
        if (animator?.isRunning == true) return
        visibility = VISIBLE
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 2600L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                phase = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    fun stopPulsing() {
        animator?.cancel()
        animator = null
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        stopPulsing()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width * 0.5f
        val cy = height * 0.5f
        val maxRadius = min(width, height) * 0.49f
        if (maxRadius <= 0f) return

        val startRadius = maxRadius * 0.46f
        val r = Color.red(haloColor)
        val g = Color.green(haloColor)
        val b = Color.blue(haloColor)

        for (i in 0 until 3) {
            val t = (phase + i / 3f) % 1f
            // Ease-out expansion
            val eased = 1f - (1f - t) * (1f - t)
            val radius = startRadius + (maxRadius - startRadius) * eased
            // Smooth fade-in then long graceful fade-out
            val envelope = sin(t * PI).toFloat() * (1f - t * 0.65f)

            val fillAlpha = (envelope * 34f).toInt().coerceIn(0, 255)
            val strokeAlpha = (envelope * 92f).toInt().coerceIn(0, 255)

            fillPaint.color = Color.argb(fillAlpha, r, g, b)
            canvas.drawCircle(cx, cy, radius, fillPaint)

            strokePaint.color = Color.argb(strokeAlpha, r, g, b)
            canvas.drawCircle(cx, cy, radius, strokePaint)
        }
    }
}
