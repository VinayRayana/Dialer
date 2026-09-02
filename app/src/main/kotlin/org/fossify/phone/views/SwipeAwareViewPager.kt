package org.fossify.phone.views

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager.widget.ViewPager

/**
 * A custom [ViewPager] that yields horizontal drag gestures to child [RecyclerView] items
 * that support swipe actions (such as swipe-to-call and swipe-to-SMS), while preserving
 * tab-switching gestures when dragging from empty areas or non-list surfaces.
 */
class SwipeAwareViewPager @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : ViewPager(context, attrs) {

    /**
     * ViewPager calls [canScroll] recursively to check if any child view under the touch point
     * can handle horizontal scrolling. If this returns true, ViewPager aborts its own swipe
     * drag interception and lets the child view (and its ItemTouchHelper) handle the gesture.
     */
    override fun canScroll(v: View, checkV: Boolean, dx: Int, x: Int, y: Int): Boolean {
        if (v is RecyclerView) {
            val childUnderTouch = v.findChildViewUnder(x.toFloat(), y.toFloat())
            if (childUnderTouch != null) {
                val position = v.getChildAdapterPosition(childUnderTouch)
                if (position != RecyclerView.NO_POSITION) {
                    return true
                }
            }
        }
        return super.canScroll(v, checkV, dx, x, y)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        return try {
            super.onInterceptTouchEvent(ev)
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        return try {
            super.onTouchEvent(ev)
        } catch (_: IllegalArgumentException) {
            false
        }
    }
}
