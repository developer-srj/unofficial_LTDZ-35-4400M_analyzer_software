package com.srj.ltdz.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import com.srj.ltdz.core.Theme
import com.srj.ltdz.core.ThemeId
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.truncate

/**
 * Bench-analyzer rotary knob matching src/ui/panel.rs.
 * Drag right/up to increase, left/down to decrease.
 */
class KnobView(context: Context) : View(context) {
    private val density = context.resources.displayMetrics.density
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    var theme: Theme = ThemeId.DARK.theme()
        set(value) {
            field = value
            invalidate()
        }

    var onTurn: ((clicks: Int) -> Unit)? = null

    private var angle = 0f
    private var pending = 0f
    private var lastX = 0f
    private var lastY = 0f

    private fun dp(v: Float): Float = v * density

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desired = dp(76f).toInt()
        setMeasuredDimension(resolveSize(desired, widthMeasureSpec), resolveSize(desired, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val r = (minOf(width, height) / 2f - dp(4f)).coerceAtLeast(dp(12f))

        fillPaint.color = theme.keyFill()
        canvas.drawCircle(cx, cy, r, fillPaint)
        strokePaint.color = theme.axis
        strokePaint.strokeWidth = dp(2f)
        canvas.drawCircle(cx, cy, r, strokePaint)

        val innerR = (r - dp(8f)).coerceAtLeast(dp(4f))
        fillPaint.color = theme.panel
        canvas.drawCircle(cx, cy, innerR, fillPaint)
        strokePaint.color = theme.grid
        strokePaint.strokeWidth = dp(1f)
        canvas.drawCircle(cx, cy, innerR, strokePaint)

        val sx = sin(angle)
        val sy = -cos(angle)
        val tipX = cx + sx * (r - dp(6f))
        val tipY = cy + sy * (r - dp(6f))
        val baseX = cx + sx * (r - dp(19f))
        val baseY = cy + sy * (r - dp(19f))
        strokePaint.color = theme.accent
        strokePaint.strokeWidth = dp(3f)
        canvas.drawLine(baseX, baseY, tipX, tipY, strokePaint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                lastX = event.x
                lastY = event.y
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - lastX
                val dy = event.y - lastY
                lastX = event.x
                lastY = event.y
                pending += (dx - dy)
                val perClick = dp(10f)
                val clicks = truncate(pending / perClick).toInt()
                if (clicks != 0) {
                    pending -= clicks * perClick
                    angle += clicks * 0.35f
                    invalidate()
                    onTurn?.invoke(clicks)
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
