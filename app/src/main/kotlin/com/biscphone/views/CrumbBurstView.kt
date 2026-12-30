package com.biscphone.views

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Lightweight hardware-accelerated particle burst overlay that scatters
 * pastel biscuit crumbs when the user cracks the biscuit in AboutActivity.
 */
class CrumbBurstView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private data class Crumb(
        var x: Float,
        var y: Float,
        var vx: Float,
        var vy: Float,
        var size: Float,
        var rotation: Float,
        var vRot: Float,
        var color: Int,
        var isCircle: Boolean
    )

    private val crumbs = ArrayList<Crumb>(32)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var animator: ValueAnimator? = null
    private var progress = 1f

    private val palette = intArrayOf(
        0xFFF2C58B.toInt(), // toasted biscuit caramel
        0xFFFBE5C8.toInt(), // warm biscuit cream
        0xFFD99B5E.toInt(), // baked crust
        0xFF67D5A4.toInt(), // BiscPhone pastel mint
        0xFFE8B47C.toInt()  // golden crumb
    )

    init {
        isClickable = false
        isFocusable = false
    }

    fun burst(originX: Float, originY: Float) {
        animator?.cancel()
        crumbs.clear()

        val density = resources.displayMetrics.density
        val count = 30
        for (i in 0 until count) {
            val angle = Random.nextDouble(0.0, Math.PI * 2.0)
            val speed = Random.nextFloat() * 11f * density + 4f * density
            crumbs.add(
                Crumb(
                    x = originX + (Random.nextFloat() - 0.5f) * 20f * density,
                    y = originY + (Random.nextFloat() - 0.5f) * 20f * density,
                    vx = (cos(angle) * speed).toFloat(),
                    vy = (sin(angle) * speed - 4.5f * density).toFloat(),
                    size = (Random.nextFloat() * 6f + 3.5f) * density,
                    rotation = Random.nextFloat() * 360f,
                    vRot = (Random.nextFloat() - 0.5f) * 18f,
                    color = palette[i % palette.size],
                    isCircle = i % 3 == 0
                )
            )
        }

        visibility = VISIBLE
        progress = 0f

        val gravity = 0.42f * density
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 950L
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                progress = anim.animatedValue as Float
                for (c in crumbs) {
                    c.x += c.vx
                    c.y += c.vy
                    c.vy += gravity
                    c.vx *= 0.985f
                    c.rotation += c.vRot
                }
                invalidate()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    crumbs.clear()
                    visibility = GONE
                }
            })
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (crumbs.isEmpty()) return

        val alpha = ((1f - progress * progress).coerceIn(0f, 1f) * 255).toInt()
        for (c in crumbs) {
            paint.color = c.color
            paint.alpha = alpha
            canvas.save()
            canvas.translate(c.x, c.y)
            canvas.rotate(c.rotation)
            val half = c.size * 0.5f
            if (c.isCircle) {
                canvas.drawCircle(0f, 0f, half, paint)
            } else {
                rect.set(-half, -half * 0.72f, half, half * 0.72f)
                canvas.drawRoundRect(rect, half * 0.35f, half * 0.35f, paint)
            }
            canvas.restore()
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        animator?.cancel()
    }
}
