package org.fossify.phone.helpers

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import org.fossify.phone.R
import kotlin.math.abs

/**
 * A reusable [ItemTouchHelper.SimpleCallback] providing Samsung-style swipe-to-call and
 * swipe-to-SMS gestures on RecyclerView rows.
 *
 * - Swipe RIGHT -> reveals green background + phone icon -> calls [onSwipeRight]
 * - Swipe LEFT  -> reveals blue background  + SMS icon   -> calls [onSwipeLeft]
 *
 * Crucially, rows SPRING BACK to position 0 instead of flying off-screen, preventing
 * any stuck background artifacts when returning from a call.
 */
class SwipeActionCallback(
    private val context: Context,
    private val onSwipeRight: (position: Int) -> Unit,
    private val onSwipeLeft: (position: Int) -> Unit,
    private val isItemSwipeable: (position: Int) -> Boolean = { true },
) : ItemTouchHelper.SimpleCallback(0, ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT) {

    companion object {
        private const val SWIPE_THRESHOLD = 0.35f
        private const val ICON_SCALE = 0.4f
    }

    private val callIcon: Drawable? = ContextCompat.getDrawable(context, R.drawable.ic_phone_vector)
    private val smsIcon: Drawable? = ContextCompat.getDrawable(context, R.drawable.ic_sms_vector)

    private val callBgColor = Color.parseColor("#4EBA87") // Pastel Mint Green
    private val smsBgColor = Color.parseColor("#64B5F6")  // Pastel Sky Blue

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var swipedActionDirection: Int = 0
    private var swipedActionPosition: Int = RecyclerView.NO_POSITION
    private var hasVibrated: Boolean = false

    override fun getMovementFlags(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder): Int {
        val pos = viewHolder.bindingAdapterPosition
        if (pos == RecyclerView.NO_POSITION || !isItemSwipeable(pos)) {
            return 0
        }
        return makeMovementFlags(0, ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT)
    }

    override fun onMove(
        recyclerView: RecyclerView,
        viewHolder: RecyclerView.ViewHolder,
        target: RecyclerView.ViewHolder,
    ): Boolean = false

    // Return Float.MAX_VALUE so ItemTouchHelper NEVER treats the gesture as a dismiss/fling off-screen.
    // Instead, upon finger release, ItemTouchHelper will ALWAYS smoothly animate the row back to 0 (spring-back).
    override fun getSwipeThreshold(viewHolder: RecyclerView.ViewHolder): Float = Float.MAX_VALUE

    override fun getSwipeEscapeVelocity(defaultValue: Float): Float = Float.MAX_VALUE

    override fun getSwipeVelocityThreshold(defaultValue: Float): Float = Float.MAX_VALUE

    override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {
        // Fallback in case ItemTouchHelper ever triggers onSwiped
        getDefaultUIUtil().clearView(viewHolder.itemView)
        viewHolder.itemView.translationX = 0f
    }

    override fun onChildDraw(
        c: Canvas,
        recyclerView: RecyclerView,
        viewHolder: RecyclerView.ViewHolder,
        dX: Float,
        dY: Float,
        actionState: Int,
        isCurrentlyActive: Boolean,
    ) {
        if (actionState != ItemTouchHelper.ACTION_STATE_SWIPE || abs(dX) <= 1f) {
            super.onChildDraw(c, recyclerView, viewHolder, dX, dY, actionState, isCurrentlyActive)
            return
        }

        val itemView = viewHolder.itemView
        val position = viewHolder.bindingAdapterPosition
        val itemWidth = itemView.width.toFloat()
        val swipeFraction = abs(dX) / if (itemWidth > 0) itemWidth else 1f

        if (isCurrentlyActive) {
            if (swipeFraction >= SWIPE_THRESHOLD) {
                if (!hasVibrated) {
                    hasVibrated = true
                    vibrate()
                }
                swipedActionDirection = if (dX > 0) ItemTouchHelper.RIGHT else ItemTouchHelper.LEFT
                swipedActionPosition = position
            } else {
                hasVibrated = false
                swipedActionDirection = 0
                swipedActionPosition = RecyclerView.NO_POSITION
            }
        }

        val swipingRight = dX > 0
        val bgColor = if (swipingRight) callBgColor else smsBgColor
        val icon = if (swipingRight) callIcon else smsIcon

        bgPaint.color = bgColor
        val bgRect = if (swipingRight) {
            RectF(itemView.left.toFloat(), itemView.top.toFloat(), itemView.left + dX, itemView.bottom.toFloat())
        } else {
            RectF(itemView.right + dX, itemView.top.toFloat(), itemView.right.toFloat(), itemView.bottom.toFloat())
        }
        c.save()
        c.clipRect(bgRect)

        c.drawRoundRect(bgRect, 28f, 28f, bgPaint)

        icon?.let { drawable ->
            val itemHeight = itemView.bottom - itemView.top
            val iconSize = (itemHeight * ICON_SCALE).toInt().coerceAtLeast(1)
            val iconMargin = (itemHeight - iconSize) / 2
            val iconTop = itemView.top + iconMargin
            val iconBottom = iconTop + iconSize

            val iconLeft: Int
            val iconRight: Int

            if (swipingRight) {
                iconLeft = itemView.left + iconMargin
                iconRight = iconLeft + iconSize
            } else {
                iconRight = itemView.right - iconMargin
                iconLeft = iconRight - iconSize
            }

            val iconAlpha = ((abs(dX) - iconMargin) / iconSize.toFloat()).coerceIn(0f, 1f)
            if (iconAlpha > 0f) {
                drawable.mutate()
                drawable.alpha = (iconAlpha * 255).toInt()
                drawable.colorFilter = PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN)
                drawable.setBounds(iconLeft, iconTop, iconRight, iconBottom)
                drawable.draw(c)
            }
        }

        c.restore()

        super.onChildDraw(c, recyclerView, viewHolder, dX, dY, actionState, isCurrentlyActive)
    }

    override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
        super.clearView(recyclerView, viewHolder)
        getDefaultUIUtil().clearView(viewHolder.itemView)

        val actionToTrigger = swipedActionDirection
        val posToTrigger = swipedActionPosition
        val itemView = viewHolder.itemView

        // Reset tracking state immediately
        swipedActionDirection = 0
        swipedActionPosition = RecyclerView.NO_POSITION
        hasVibrated = false

        if (actionToTrigger != 0 && posToTrigger != RecyclerView.NO_POSITION) {
            // Animate card smoothly sliding off and disappearing (fading out)
            val targetX = if (actionToTrigger == ItemTouchHelper.RIGHT) {
                itemView.width.toFloat().coerceAtLeast(600f)
            } else {
                -itemView.width.toFloat().coerceAtLeast(600f)
            }

            itemView.animate()
                .translationX(targetX)
                .alpha(0f)
                .setDuration(200)
                .withEndAction {
                    // Trigger the call or SMS action once disappeared
                    recyclerView.post {
                        if (actionToTrigger == ItemTouchHelper.RIGHT) {
                            onSwipeRight(posToTrigger)
                        } else if (actionToTrigger == ItemTouchHelper.LEFT) {
                            onSwipeLeft(posToTrigger)
                        }
                    }

                    // Cooldown: after 600ms, reset to 0 and fade back in to original state
                    itemView.postDelayed({
                        itemView.animate().cancel()
                        itemView.translationX = 0f
                        itemView.alpha = 0f
                        recyclerView.post {
                            recyclerView.adapter?.notifyItemChanged(posToTrigger)
                        }
                        itemView.animate()
                            .alpha(1f)
                            .setDuration(250)
                            .start()
                    }, 600)
                }
                .start()
        } else {
            // Cancelled drag: reset to original position
            itemView.animate().cancel()
            itemView.translationX = 0f
            itemView.alpha = 1f
        }
    }

    @SuppressLint("MissingPermission")
    private fun vibrate() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val manager = context.getSystemService(VibratorManager::class.java)
                manager?.defaultVibrator?.vibrate(
                    VibrationEffect.createOneShot(30, VibrationEffect.DEFAULT_AMPLITUDE)
                )
            } else {
                @Suppress("DEPRECATION")
                val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator?.vibrate(VibrationEffect.createOneShot(30, VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                    @Suppress("DEPRECATION")
                    vibrator?.vibrate(30)
                }
            }
        } catch (_: Exception) {
        }
    }
}
