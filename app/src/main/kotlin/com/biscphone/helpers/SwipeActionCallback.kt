package com.biscphone.helpers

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
import android.view.View
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import com.biscphone.R
import kotlin.math.abs

/**
 * A reusable [ItemTouchHelper.SimpleCallback] providing swipe-to-call and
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
    private val isViewHolderSwipeable: ((RecyclerView.ViewHolder) -> Boolean)? = null,
) : ItemTouchHelper.SimpleCallback(0, ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT) {

    companion object {
        private const val SWIPE_THRESHOLD = 0.35f
        private const val ICON_SCALE = 0.4f

        @Volatile
        var activeSwipingViewHolder: RecyclerView.ViewHolder? = null
        @Volatile
        private var pendingReappearView: View? = null
        @Volatile
        private var pendingReappearAdapter: RecyclerView.Adapter<*>? = null
        @Volatile
        private var pendingReappearPosition: Int = RecyclerView.NO_POSITION

        fun resetPendingSwipeState() {
            activeSwipingViewHolder = null
            val view = pendingReappearView
            val adapter = pendingReappearAdapter
            val pos = pendingReappearPosition

            pendingReappearView = null
            pendingReappearAdapter = null
            pendingReappearPosition = RecyclerView.NO_POSITION

            view?.apply {
                animate().cancel()
                translationX = 0f
                alpha = 1f
            }
            if (pos != RecyclerView.NO_POSITION) {
                adapter?.notifyItemChanged(pos)
            }
        }
    }

    private val callIcon: Drawable? = ContextCompat.getDrawable(context, R.drawable.ic_phone_vector)
    private val smsIcon: Drawable? = ContextCompat.getDrawable(context, R.drawable.ic_sms_vector)

    private val callBgColor = Color.parseColor("#47B887") // Matte Pastel Mint
    private val smsBgColor = Color.parseColor("#63AEEC")  // Matte Pastel Sky
    private val cornerRadiusPx = context.resources.getDimension(R.dimen.card_corner_radius)

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var firedPosition: Int = RecyclerView.NO_POSITION

    override fun getMovementFlags(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder): Int {
        val pos = viewHolder.bindingAdapterPosition
        if (pos == RecyclerView.NO_POSITION || !isItemSwipeable(pos)) {
            return 0
        }
        if (isViewHolderSwipeable != null && !isViewHolderSwipeable.invoke(viewHolder)) {
            return 0
        }
        return makeMovementFlags(0, ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT)
    }

    override fun onMove(
        recyclerView: RecyclerView,
        viewHolder: RecyclerView.ViewHolder,
        target: RecyclerView.ViewHolder,
    ): Boolean = false

    override fun getSwipeThreshold(viewHolder: RecyclerView.ViewHolder): Float = SWIPE_THRESHOLD

    override fun getSwipeEscapeVelocity(defaultValue: Float): Float = defaultValue * 2f

    override fun getSwipeVelocityThreshold(defaultValue: Float): Float = defaultValue

    override fun getAnimationDuration(
        recyclerView: RecyclerView,
        animationType: Int,
        animateDx: Float,
        animateDy: Float,
    ): Long = 200L

    override fun onSelectedChanged(viewHolder: RecyclerView.ViewHolder?, actionState: Int) {
        super.onSelectedChanged(viewHolder, actionState)
        if (actionState == ItemTouchHelper.ACTION_STATE_SWIPE) {
            activeSwipingViewHolder = viewHolder
        }
    }

    override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {
        activeSwipingViewHolder = null
        val position = viewHolder.bindingAdapterPosition
        val itemView = viewHolder.itemView
        val recyclerView = itemView.parent as? RecyclerView

        // Immediately hide the card and reset translationX so no green canvas remains
        itemView.animate().cancel()
        itemView.alpha = 0f
        itemView.translationX = 0f
        getDefaultUIUtil().clearView(itemView)

        firedPosition = RecyclerView.NO_POSITION

        val targetAdapter = viewHolder.bindingAdapter ?: recyclerView?.adapter

        if (position != RecyclerView.NO_POSITION) {
            pendingReappearView = itemView
            pendingReappearPosition = position
            pendingReappearAdapter = targetAdapter

            // Trigger call or SMS
            if (direction == ItemTouchHelper.RIGHT) {
                onSwipeRight(position)
            } else if (direction == ItemTouchHelper.LEFT) {
                onSwipeLeft(position)
            }

            // Cooldown: after 600ms, smoothly fade back in
            itemView.postDelayed({
                if (pendingReappearView === itemView) {
                    itemView.translationX = 0f
                    itemView.animate().cancel()
                    itemView.animate()
                        .alpha(1f)
                        .setDuration(250)
                        .withEndAction {
                            itemView.alpha = 1f
                            itemView.translationX = 0f
                            targetAdapter?.notifyItemChanged(position)
                            if (pendingReappearView === itemView) {
                                pendingReappearView = null
                                pendingReappearAdapter = null
                                pendingReappearPosition = RecyclerView.NO_POSITION
                            }
                        }
                        .start()
                }
            }, 600)
        }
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
        if (actionState != ItemTouchHelper.ACTION_STATE_SWIPE || abs(dX) <= 1f || viewHolder !== activeSwipingViewHolder) {
            super.onChildDraw(c, recyclerView, viewHolder, dX, dY, actionState, isCurrentlyActive)
            return
        }

        val itemView = viewHolder.itemView
        val position = viewHolder.bindingAdapterPosition
        val itemWidth = itemView.width.toFloat()
        val swipeFraction = abs(dX) / if (itemWidth > 0) itemWidth else 1f

        if (isCurrentlyActive) {
            if (swipeFraction >= SWIPE_THRESHOLD && firedPosition != position) {
                firedPosition = position
                vibrate()
            } else if (swipeFraction < SWIPE_THRESHOLD && firedPosition == position) {
                firedPosition = RecyclerView.NO_POSITION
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

        c.drawRoundRect(bgRect, cornerRadiusPx, cornerRadiusPx, bgPaint)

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

        if (activeSwipingViewHolder === viewHolder) {
            activeSwipingViewHolder = null
        }

        if (pendingReappearView !== viewHolder.itemView) {
            viewHolder.itemView.animate().cancel()
            viewHolder.itemView.translationX = 0f
            viewHolder.itemView.alpha = 1f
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
