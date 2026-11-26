package com.vdl.android.ui

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.constraintlayout.widget.ConstraintLayout
import kotlin.math.abs

/**
 * 识别明显以水平方向为主的滑动手势并回调（参数为手指是否向右移动），
 * 用于在时间轴的两个子页之间切换。只观察事件、不消费事件，
 * 因此纵向滚动、下拉刷新和点击都不受影响。
 */
class SwipeToggleLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : ConstraintLayout(context, attrs, defStyleAttr) {

    var onHorizontalSwipe: ((rightward: Boolean) -> Unit)? = null

    private val minDistance = ViewConfiguration.get(context).scaledTouchSlop * 4f
    private var downX = 0f
    private var downY = 0f
    private var tracking = false

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                tracking = true
            }

            MotionEvent.ACTION_CANCEL -> tracking = false

            MotionEvent.ACTION_UP -> {
                if (tracking) {
                    tracking = false
                    val dx = ev.x - downX
                    val dy = ev.y - downY
                    if (abs(dx) > minDistance && abs(dx) > abs(dy) * 1.5f) {
                        onHorizontalSwipe?.invoke(dx > 0)
                    }
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }
}
