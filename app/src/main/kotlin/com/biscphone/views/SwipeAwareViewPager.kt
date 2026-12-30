package com.biscphone.views

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.animation.PathInterpolator
import android.widget.Scroller
import androidx.viewpager.widget.ViewPager
import kotlin.math.abs

/**
 * A non-swipeable [ViewPager] where tab switching is driven exclusively
 * by tapping the bottom navigation items, leaving horizontal gestures free
 * for swipe-to-call and swipe-to-SMS row actions, while delivering a fluid
 * ease-out crossfade-and-glide transition between tabs.
 */
class SwipeAwareViewPager @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : ViewPager(context, attrs) {

    init {
        installSmoothScroller(context)
        setPageTransformer(false) { page, position ->
            val absPos = abs(position)
            when {
                absPos >= 1f -> {
                    page.alpha = 0f
                    page.scaleX = 0.97f
                    page.scaleY = 0.97f
                    page.translationX = 0f
                }

                else -> {
                    // Fluid depth + gentle horizontal parallax + crisp crossfade
                    page.alpha = (1f - absPos * 0.72f).coerceIn(0f, 1f)
                    val scale = 0.975f + (1f - absPos) * 0.025f
                    page.scaleX = scale
                    page.scaleY = scale
                    page.translationX = -position * page.width * 0.22f
                }
            }
        }
    }

    private fun installSmoothScroller(context: Context) {
        try {
            val scrollerField = ViewPager::class.java.getDeclaredField("mScroller")
            scrollerField.isAccessible = true
            scrollerField.set(this, FluidTabScroller(context))
        } catch (_: Exception) {
        }
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean = false

    override fun onTouchEvent(ev: MotionEvent): Boolean = false

    private class FluidTabScroller(context: Context) : Scroller(
        context,
        PathInterpolator(0.22f, 1f, 0.36f, 1f)
    ) {
        override fun startScroll(startX: Int, startY: Int, dx: Int, dy: Int, duration: Int) {
            super.startScroll(startX, startY, dx, dy, 260)
        }

        override fun startScroll(startX: Int, startY: Int, dx: Int, dy: Int) {
            super.startScroll(startX, startY, dx, dy, 260)
        }
    }
}
