package com.biscphone.views

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.biscphone.R
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * Matte liquid-glass pill slider for incoming calls.
 * Slide right -> Accept (active theme accent), slide left -> Decline (pastel coral).
 * Features directional glass wash, animated shimmer chevrons, progressive haptic ticks,
 * luminous breathing thumb, and elastic spring-back physics.
 */
class IncomingCallSliderView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var onAccept: (() -> Unit)? = null
    var onDecline: (() -> Unit)? = null
    var onDragProgressChanged: ((Float) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val trackRect = RectF()
    private val innerTrackRect = RectF()
    private val chevronPath = Path()

    private var acceptColor: Int = 0xFF67D5A4.toInt()
    private var declineColor: Int = 0xFFFF8A96.toInt()
    private var neutralThumbColor: Int = 0xFFF2F4F8.toInt()

    private var acceptDrawable: Drawable? = ContextCompat.getDrawable(context, R.drawable.ic_call_accept)?.mutate()
    private var declineDrawable: Drawable? = ContextCompat.getDrawable(context, R.drawable.ic_call_end)?.mutate()
    private var thumbDrawable: Drawable? = ContextCompat.getDrawable(context, R.drawable.ic_phone_vector)?.mutate()

    // -1f = full decline (left in LTR), 0f = center, +1f = full accept (right in LTR)
    private var dragProgress: Float = 0f
    private var isDragging = false
    private var hasTriggered = false
    private var midHapticFired = false
    private var thresholdHapticFired = false
    private var touchDownX = 0f
    private var startProgress = 0f

    private var idlePhase = 0f
    private var chevronVisibility = 1f
    private var thumbScale = 1f

    private var idleAnimator: ValueAnimator? = null
    private var springAnimator: ValueAnimator? = null
    private var chevronFadeAnimator: ValueAnimator? = null
    private var thumbScaleAnimator: ValueAnimator? = null

    private val trackBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val trackBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.15f * density
    }
    private val directionalWashPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val endCapPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val chevronPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.0f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val thumbGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumbRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * density
    }

    private var lastW = 0
    private var lastH = 0

    fun setThemeColors(accept: Int, decline: Int) {
        acceptColor = accept
        declineColor = decline
        invalidate()
    }

    fun setAcceptIconRes(@DrawableRes resId: Int) {
        acceptDrawable = ContextCompat.getDrawable(context, resId)?.mutate()
        invalidate()
    }

    fun reset() {
        springAnimator?.cancel()
        hasTriggered = false
        isDragging = false
        midHapticFired = false
        thresholdHapticFired = false
        setProgressInternal(0f)
        animateChevronVisibility(1f)
        animateThumbScale(1f)
    }

    fun startIdleAnimations() {
        if (idleAnimator?.isRunning == true) return
        idleAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 2100L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                idlePhase = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    fun stopAnimations() {
        idleAnimator?.cancel()
        idleAnimator = null
        springAnimator?.cancel()
        springAnimator = null
        chevronFadeAnimator?.cancel()
        thumbScaleAnimator?.cancel()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startIdleAnimations()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        stopAnimations()
    }

    private fun isRtl(): Boolean = layoutDirection == LAYOUT_DIRECTION_RTL

    private fun getMaxTravel(): Float {
        val h = height.toFloat()
        val thumbRadius = h * 0.39f
        val padding = h * 0.11f
        return ((width * 0.5f) - padding - thumbRadius).coerceAtLeast(1f)
    }

    private fun setProgressInternal(value: Float) {
        val clamped = value.coerceIn(-1f, 1f)
        if (dragProgress != clamped) {
            dragProgress = clamped
            onDragProgressChanged?.invoke(dragProgress)
            invalidate()
        }
    }

    private fun animateChevronVisibility(target: Float) {
        chevronFadeAnimator?.cancel()
        chevronFadeAnimator = ValueAnimator.ofFloat(chevronVisibility, target).apply {
            duration = 160L
            addUpdateListener {
                chevronVisibility = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun animateThumbScale(target: Float) {
        thumbScaleAnimator?.cancel()
        thumbScaleAnimator = ValueAnimator.ofFloat(thumbScale, target).apply {
            duration = 150L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                thumbScale = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled || hasTriggered) return false

        val maxTravel = getMaxTravel()
        val rtlSign = if (isRtl()) -1f else 1f

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val centerX = width * 0.5f + dragProgress * rtlSign * maxTravel
                val grabRadius = height * 0.65f
                if (abs(event.x - centerX) > grabRadius) {
                    return false
                }
                parent?.requestDisallowInterceptTouchEvent(true)
                springAnimator?.cancel()
                isDragging = true
                touchDownX = event.x
                startProgress = dragProgress
                midHapticFired = false
                thresholdHapticFired = false
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                animateChevronVisibility(0f)
                animateThumbScale(1.07f)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (!isDragging) return false
                val dx = (event.x - touchDownX) * rtlSign
                val nextProgress = (startProgress + dx / maxTravel).coerceIn(-1f, 1f)
                setProgressInternal(nextProgress)

                val absP = abs(nextProgress)
                if (absP >= 0.45f && !midHapticFired) {
                    midHapticFired = true
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                } else if (absP < 0.35f) {
                    midHapticFired = false
                }

                if (absP >= 0.82f && !thresholdHapticFired) {
                    thresholdHapticFired = true
                    val confirmFeedback = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        HapticFeedbackConstants.CONFIRM
                    } else {
                        HapticFeedbackConstants.LONG_PRESS
                    }
                    performHapticFeedback(confirmFeedback)
                } else if (absP < 0.72f) {
                    thresholdHapticFired = false
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!isDragging) return false
                isDragging = false
                parent?.requestDisallowInterceptTouchEvent(false)
                animateThumbScale(1f)

                val absP = abs(dragProgress)
                if (event.actionMasked == MotionEvent.ACTION_UP && absP >= 0.80f) {
                    hasTriggered = true
                    val target = if (dragProgress > 0f) 1f else -1f
                    springAnimator?.cancel()
                    springAnimator = ValueAnimator.ofFloat(dragProgress, target).apply {
                        duration = 120L
                        interpolator = DecelerateInterpolator()
                        addUpdateListener {
                            setProgressInternal(it.animatedValue as Float)
                        }
                        start()
                    }
                    if (target > 0f) {
                        onAccept?.invoke()
                    } else {
                        onDecline?.invoke()
                    }
                } else {
                    // Elastic spring-back to center
                    animateChevronVisibility(1f)
                    springAnimator?.cancel()
                    springAnimator = ValueAnimator.ofFloat(dragProgress, 0f).apply {
                        duration = 280L
                        interpolator = OvershootInterpolator(1.35f)
                        addUpdateListener {
                            setProgressInternal(it.animatedValue as Float)
                        }
                        start()
                    }
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val cornerRadius = h * 0.5f
        val borderInset = trackBorderPaint.strokeWidth * 0.5f
        trackRect.set(borderInset, borderInset, w - borderInset, h - borderInset)
        innerTrackRect.set(2f * density, 2f * density, w - 2f * density, h - 2f * density)

        if (width != lastW || height != lastH) {
            trackBgPaint.shader = LinearGradient(
                0f, 0f, 0f, h,
                0xD6121620.toInt(),
                0xE0090B10.toInt(),
                Shader.TileMode.CLAMP
            )
            trackBorderPaint.shader = LinearGradient(
                0f, 0f, 0f, h,
                0x36FFFFFF,
                0x10FFFFFF,
                Shader.TileMode.CLAMP
            )
            lastW = width
            lastH = height
        }

        // 1. Frosted liquid-glass capsule base
        canvas.drawRoundRect(trackRect, cornerRadius, cornerRadius, trackBgPaint)

        // 2. Directional color wash inside capsule while dragging
        val absP = abs(dragProgress)
        if (absP > 0.02f) {
            val isAcceptSide = dragProgress > 0f
            val washColor = if (isAcceptSide) acceptColor else declineColor
            val r = Color.red(washColor)
            val g = Color.green(washColor)
            val b = Color.blue(washColor)
            val peakAlpha = (absP * 92f).toInt().coerceIn(0, 120)
            val fromRight = (isAcceptSide && !isRtl()) || (!isAcceptSide && isRtl())
            directionalWashPaint.shader = LinearGradient(
                if (fromRight) w else 0f,
                0f,
                if (fromRight) w * 0.25f else w * 0.75f,
                0f,
                Color.argb(peakAlpha, r, g, b),
                Color.argb(0, r, g, b),
                Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(innerTrackRect, cornerRadius, cornerRadius, directionalWashPaint)
        }

        // 3. Glass highlight border
        canvas.drawRoundRect(trackRect, cornerRadius, cornerRadius, trackBorderPaint)

        val cy = h * 0.5f
        val maxTravel = getMaxTravel()
        val rtlSign = if (isRtl()) -1f else 1f
        val thumbRadius = h * 0.385f
        val leftCapX = h * 0.5f
        val rightCapX = w - h * 0.5f

        val declineCapX = if (isRtl()) rightCapX else leftCapX
        val acceptCapX = if (isRtl()) leftCapX else rightCapX

        // 4. End-cap icon zones (Decline on left, Accept on right)
        val declineBoost = if (dragProgress < 0f) absP else 0f
        val acceptBoost = if (dragProgress > 0f) absP else 0f
        val declineDim = if (dragProgress > 0f) (1f - absP * 0.7f) else 1f
        val acceptDim = if (dragProgress < 0f) (1f - absP * 0.7f) else 1f

        drawEndCap(
            canvas = canvas,
            cx = declineCapX,
            cy = cy,
            baseRadius = h * 0.33f,
            color = declineColor,
            boost = declineBoost,
            alphaFactor = declineDim,
            drawable = declineDrawable
        )
        drawEndCap(
            canvas = canvas,
            cx = acceptCapX,
            cy = cy,
            baseRadius = h * 0.33f,
            color = acceptColor,
            boost = acceptBoost,
            alphaFactor = acceptDim,
            drawable = acceptDrawable
        )

        // 5. Subtle animated shimmer chevrons when idle
        if (chevronVisibility > 0.02f) {
            drawShimmerChevrons(canvas, w * 0.5f, cy, maxTravel, direction = -rtlSign, color = declineColor)
            drawShimmerChevrons(canvas, w * 0.5f, cy, maxTravel, direction = rtlSign, color = acceptColor)
        }

        // 6. Luminous center draggable thumb
        val thumbX = w * 0.5f + dragProgress * rtlSign * maxTravel
        val breathing = if (!isDragging) (0.5f + 0.5f * sin(idlePhase * 2.0 * PI).toFloat()) else 0f
        val activeThumbRadius = thumbRadius * thumbScale

        val thumbColor = when {
            dragProgress > 0f -> ColorUtils.blendARGB(neutralThumbColor, acceptColor, (absP * 1.15f).coerceAtMost(1f))
            dragProgress < 0f -> ColorUtils.blendARGB(neutralThumbColor, declineColor, (absP * 1.15f).coerceAtMost(1f))
            else -> neutralThumbColor
        }

        // Soft ambient glow behind thumb
        val glowRadius = activeThumbRadius * (1.28f + breathing * 0.16f + absP * 0.18f)
        val glowColor = when {
            dragProgress > 0f -> acceptColor
            dragProgress < 0f -> declineColor
            else -> acceptColor
        }
        val glowAlpha = ((28f + breathing * 26f + absP * 68f)).toInt().coerceIn(0, 140)
        thumbGlowPaint.shader = RadialGradient(
            thumbX,
            cy,
            glowRadius,
            intArrayOf(
                Color.argb(glowAlpha, Color.red(glowColor), Color.green(glowColor), Color.blue(glowColor)),
                Color.TRANSPARENT
            ),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(thumbX, cy, glowRadius, thumbGlowPaint)

        // Thumb body
        thumbPaint.color = thumbColor
        canvas.drawCircle(thumbX, cy, activeThumbRadius, thumbPaint)

        // Crisp subtle inner rim
        thumbRimPaint.color = Color.argb(65, 255, 255, 255)
        canvas.drawCircle(thumbX, cy, activeThumbRadius - thumbRimPaint.strokeWidth * 0.5f, thumbRimPaint)

        // Thumb handset icon (rotates smoothly into accept or decline angle as user drags)
        val icon = thumbDrawable
        if (icon != null) {
            val iconHalf = (activeThumbRadius * 0.44f).toInt()
            val iconTint = if (ColorUtils.calculateLuminance(thumbColor) > 0.42) 0xFF0A0D10.toInt() else Color.WHITE
            icon.setTint(iconTint)
            val rotation = when {
                dragProgress > 0f -> -18f * absP
                dragProgress < 0f -> 135f * absP
                else -> 0f
            }
            canvas.save()
            canvas.rotate(rotation, thumbX, cy)
            icon.setBounds(
                (thumbX - iconHalf).toInt(),
                (cy - iconHalf).toInt(),
                (thumbX + iconHalf).toInt(),
                (cy + iconHalf).toInt()
            )
            icon.draw(canvas)
            canvas.restore()
        }
    }

    private fun drawEndCap(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        baseRadius: Float,
        color: Int,
        boost: Float,
        alphaFactor: Float,
        drawable: Drawable?
    ) {
        val r = Color.red(color)
        val g = Color.green(color)
        val b = Color.blue(color)
        val bgAlpha = ((34f + boost * 75f) * alphaFactor).toInt().coerceIn(0, 140)
        endCapPaint.color = Color.argb(bgAlpha, r, g, b)
        val radius = baseRadius * (1f + boost * 0.14f)
        canvas.drawCircle(cx, cy, radius, endCapPaint)

        if (drawable != null) {
            val half = (baseRadius * 0.46f * (1f + boost * 0.1f)).toInt()
            val iconAlpha = ((185f + boost * 70f) * alphaFactor).toInt().coerceIn(0, 255)
            drawable.setTint(Color.argb(iconAlpha, r, g, b))
            drawable.setBounds(
                (cx - half).toInt(),
                (cy - half).toInt(),
                (cx + half).toInt(),
                (cy + half).toInt()
            )
            drawable.draw(canvas)
        }
    }

    private fun drawShimmerChevrons(
        canvas: Canvas,
        centerX: Float,
        cy: Float,
        maxTravel: Float,
        direction: Float,
        color: Int
    ) {
        val startOffset = maxTravel * 0.46f
        val spacing = 9.5f * density
        val size = 4.6f * density
        val r = Color.red(color)
        val g = Color.green(color)
        val b = Color.blue(color)

        for (i in 0 until 2) {
            val wave = ((idlePhase * 1.4f - i * 0.22f) % 1f + 1f) % 1f
            val pulse = sin(wave * PI).toFloat()
            val alpha = (pulse * 125f * chevronVisibility).toInt().coerceIn(0, 160)
            if (alpha < 4) continue

            val drift = (wave - 0.5f) * 4f * density
            val x = centerX + direction * (startOffset + i * spacing + drift)

            chevronPath.reset()
            chevronPath.moveTo(x - direction * size * 0.65f, cy - size)
            chevronPath.lineTo(x + direction * size * 0.45f, cy)
            chevronPath.lineTo(x - direction * size * 0.65f, cy + size)

            chevronPaint.color = Color.argb(alpha, r, g, b)
            canvas.drawPath(chevronPath, chevronPaint)
        }
    }
}
