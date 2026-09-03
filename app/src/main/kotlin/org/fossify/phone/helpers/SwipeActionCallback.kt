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
    private var firedPosition: Int = RecyclerView.NO_POSITION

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

    override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {
        val position = viewHolder.bindingAdapterPosition
        val itemView = viewHolder.itemView
        val recyclerView = itemView.parent as? RecyclerView

        getDefaultUIUtil().clearView(itemView)
        itemView.translationX = 0f
        itemView.alpha = 1f

        if (position != RecyclerView.NO_POSITION) {
            recyclerView?.post {
                recyclerView.adapter?.notifyItemChanged(position)
            }

            recyclerView?.postDelayed({
                if (direction == ItemTouchHelper.RIGHT) {
                    onSwipeRight(position)
                } else if (direction == ItemTouchHelper.LEFT) {
                    onSwipeLeft(position)
                }
            }, 100)
        }
        firedPosition = RecyclerView.NO_POSITION
    }

    override fun getSwipeThreshold(viewHolder: RecyclerView.ViewHolder): Float = SWIPE_THRESHOLD

    override fun getSwipeEscapeVelocity(defaultValue: Float): Float = defaultValue * 3f

    override fun getSwipeVelocityThreshold(defaultValue: Float): Float = defaultValue * 0.5f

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

        if (swipeFraction >= SWIPE_THRESHOLD && firedPosition != position && isCurrentlyActive) {
            firedPosition = position
            vibrate()
        } else if (swipeFraction < SWIPE_THRESHOLD && firedPosition == position) {
            firedPosition = RecyclerView.NO_POSITION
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
        viewHolder.itemView.translationX = 0f
        viewHolder.itemView.alpha = 1f
        val pos = viewHolder.bindingAdapterPosition
        if (pos != RecyclerView.NO_POSITION) {
            recyclerView.post {
                recyclerView.adapter?.notifyItemChanged(pos)
            }
        }
        firedPosition = RecyclerView.NO_POSITION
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
