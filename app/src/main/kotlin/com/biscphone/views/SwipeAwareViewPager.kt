package com.biscphone.views

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import androidx.viewpager.widget.ViewPager

/**
 * A non-swipeable [ViewPager] where tab switching is driven exclusively
 * by tapping the bottom navigation items, leaving horizontal gestures free
 * for swipe-to-call and swipe-to-SMS row actions.
 */
class SwipeAwareViewPager @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : ViewPager(context, attrs) {

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean = false

    override fun onTouchEvent(ev: MotionEvent): Boolean = false
}
