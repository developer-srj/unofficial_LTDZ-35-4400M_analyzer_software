package com.srj.ltdz.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.srj.ltdz.core.Theme
import com.srj.ltdz.core.ThemeId
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

data class RadialOption(
    val id: String,
    val label: String,
    val active: Boolean = false,
    val activeColor: Int? = null,
    val badgeColor: Int? = null,
)

/**
 * Full-overlay movable floating dot with hold-to-open radial half-circle menu and slide-to-select.
 * Touches outside the dot pass straight through to underlying views when collapsed.
 */
class RadialDotMenuView(context: Context) : View(context) {
    private val density = context.resources.displayMetrics.density
    private val dm = context.resources.displayMetrics
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val handler = Handler(Looper.getMainLooper())

    var theme: Theme = ThemeId.DARK.theme()
        set(value) {
            field = value
            invalidate()
        }

    var options: List<RadialOption> = emptyList()
        set(value) {
            field = value
            invalidate()
        }

    /** Optional dot icon text (e.g. "☰"). If empty, draws a crisp glowing dot. */
    var dotLabel: String = ""
        set(value) {
            field = value
            invalidate()
        }

    /** Optional dot ring/center color (e.g. green idle, red sweeping). */
    var dotAccentColor: Int? = null
        set(value) {
            field = value
            invalidate()
        }

    /** Default normalized position (0..1) if user hasn't dragged the dot yet. */
    var defaultFracX: Float = 0.94f
    var defaultFracY: Float = 0.84f

    var onSelect: ((option: RadialOption) -> Unit)? = null
    var onPositionChanged: ((fracX: Float, fracY: Float) -> Unit)? = null

    private var dotX = -1f
    private var dotY = -1f
    private var hasInitialPos = false

    private var isDown = false
    private var isDragging = false
    private var isExpanded = false
    private var holdOpened = false
    private var downX = 0f
    private var downY = 0f
    private var hoveredIndex = -1

    private var itemPositions: List<Pair<Float, Float>> = emptyList()

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    private val pillRect = RectF()

    private val longPressRunnable = Runnable {
        if (isDown && !isDragging && options.isNotEmpty()) {
            isExpanded = true
            holdOpened = true
            hoveredIndex = -1
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            computeItemPositions()
            invalidate()
        }
    }

    private fun dp(v: Float): Float = v * density
    private fun spPx(v: Float): Float = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, dm)

    private fun dotRadius(): Float = dp(22f)
    private fun itemRadius(): Float = if (options.size <= 5) dp(27f) else dp(22f)

    fun setNormalizedPosition(fracX: Float, fracY: Float) {
        if (fracX in 0f..1f && fracY in 0f..1f) {
            defaultFracX = fracX
            defaultFracY = fracY
            if (width > 0 && height > 0) {
                dotX = (fracX * width).coerceIn(dotRadius() + dp(4f), width - dotRadius() - dp(4f))
                dotY = (fracY * height).coerceIn(dotRadius() + dp(4f), height - dotRadius() - dp(4f))
                hasInitialPos = true
                invalidate()
            }
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        val minX = dotRadius() + dp(4f)
        val maxX = (w - dotRadius() - dp(4f)).coerceAtLeast(minX)
        val minY = dotRadius() + dp(4f)
        val maxY = (h - dotRadius() - dp(4f)).coerceAtLeast(minY)
        if (!hasInitialPos) {
            dotX = (defaultFracX * w).coerceIn(minX, maxX)
            dotY = (defaultFracY * h).coerceIn(minY, maxY)
            hasInitialPos = true
        } else {
            dotX = dotX.coerceIn(minX, maxX)
            dotY = dotY.coerceIn(minY, maxY)
        }
        if (isExpanded) computeItemPositions()
    }

    private fun computeItemPositions() {
        val count = options.size
        if (count == 0) {
            itemPositions = emptyList()
            return
        }

        // Open half-circle away from whichever horizontal edge the dot is closer to.
        val openLeft = dotX > width * 0.5f
        val rItem = itemRadius()
        val pad = rItem + dp(10f)
        val minDist = rItem * 2f + dp(10f)

        val positions = ArrayList<Pair<Float, Float>>(count)
        if (count <= 5) {
            val r = dp(90f)
            val baseAngle = if (openLeft) PI else 0.0
            val spread = if (count <= 1) 0.0 else PI * 0.88
            val startAngle = baseAngle - spread / 2.0
            val step = if (count > 1) spread / (count - 1) else 0.0
            for (i in 0 until count) {
                val a = if (openLeft) startAngle + step * i else (startAngle + spread) - step * i
                var x = dotX + (cos(a) * r).toFloat()
                var y = dotY + (sin(a) * r).toFloat()
                if (dotY < r + pad && sin(a) < 0) {
                    y = dotY + kotlin.math.abs((sin(a) * r).toFloat())
                } else if (dotY > height - r - pad && sin(a) > 0) {
                    y = dotY - kotlin.math.abs((sin(a) * r).toFloat())
                }
                x = x.coerceIn(pad, (width - pad).coerceAtLeast(pad))
                y = y.coerceIn(pad, (height - pad).coerceAtLeast(pad))
                positions.add(x to y)
            }
        } else {
            // Spacious two-tier radial fan for the 9 tabs so every bubble has wide clearance.
            val innerCount = 4
            val outerCount = count - innerCount
            val innerR = dp(96f)
            val outerR = dp(164f)

            val verticalBias = when {
                dotY < height * 0.35f -> 0.24 * PI
                dotY > height * 0.65f -> -0.24 * PI
                else -> 0.0
            }
            val centerAngle = if (openLeft) PI - verticalBias else verticalBias

            val innerSpread = PI * 0.72
            for (i in 0 until innerCount) {
                val t = if (innerCount > 1) i.toDouble() / (innerCount - 1) - 0.5 else 0.0
                val a = centerAngle + t * innerSpread
                val x = (dotX + cos(a) * innerR).toFloat().coerceIn(pad, (width - pad).coerceAtLeast(pad))
                val y = (dotY + sin(a) * innerR).toFloat().coerceIn(pad, (height - pad).coerceAtLeast(pad))
                positions.add(x to y)
            }

            val outerSpread = PI * 0.78
            for (i in 0 until outerCount) {
                val t = if (outerCount > 1) i.toDouble() / (outerCount - 1) - 0.5 else 0.0
                val a = centerAngle + t * outerSpread
                val x = (dotX + cos(a) * outerR).toFloat().coerceIn(pad, (width - pad).coerceAtLeast(pad))
                val y = (dotY + sin(a) * outerR).toFloat().coerceIn(pad, (height - pad).coerceAtLeast(pad))
                positions.add(x to y)
            }
        }

        // Relaxation pass: guarantee zero bubble overlap even when clamped near screen corners.
        val minX = pad
        val maxX = (width - pad).coerceAtLeast(pad)
        val minY = pad
        val maxY = (height - pad).coerceAtLeast(pad)
        val pts = Array(count) { i -> floatArrayOf(positions[i].first, positions[i].second) }
        repeat(8) {
            for (i in 0 until count) {
                for (j in i + 1 until count) {
                    var dx = pts[j][0] - pts[i][0]
                    var dy = pts[j][1] - pts[i][1]
                    var dist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
                    if (dist < minDist) {
                        if (dist < 0.001f) {
                            dx = 1f
                            dy = 0f
                            dist = 1f
                        }
                        val push = (minDist - dist) / 2f
                        val nx = dx / dist
                        val ny = dy / dist
                        pts[i][0] = (pts[i][0] - nx * push).coerceIn(minX, maxX)
                        pts[i][1] = (pts[i][1] - ny * push).coerceIn(minY, maxY)
                        pts[j][0] = (pts[j][0] + nx * push).coerceIn(minX, maxX)
                        pts[j][1] = (pts[j][1] + ny * push).coerceIn(minY, maxY)
                    }
                }
            }
        }
        // Also ensure no bubble overlaps the anchor dot itself.
        val dotClear = dotRadius() + rItem + dp(8f)
        for (i in 0 until count) {
            val dx = pts[i][0] - dotX
            val dy = pts[i][1] - dotY
            val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
            if (dist in 0.001f..dotClear) {
                val push = dotClear - dist
                pts[i][0] = (pts[i][0] + (dx / dist) * push).coerceIn(minX, maxX)
                pts[i][1] = (pts[i][1] + (dy / dist) * push).coerceIn(minY, maxY)
            }
        }

        itemPositions = pts.map { it[0] to it[1] }
    }

    private fun hitItemIndex(x: Float, y: Float, generous: Boolean): Int {
        val hitR = itemRadius() + if (generous) dp(20f) else dp(8f)
        var best = -1
        var bestDist = hitR
        for (i in itemPositions.indices) {
            val (ix, iy) = itemPositions[i]
            val d = hypot((x - ix).toDouble(), (y - iy).toDouble()).toFloat()
            if (d < bestDist) {
                bestDist = d
                best = i
            }
        }
        return best
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!hasInitialPos) return

        val th = theme
        val accent = dotAccentColor ?: th.accent

        // Dim veil + radial options when expanded.
        if (isExpanded) {
            fillPaint.color = Theme.withAlpha(Color.BLACK, 72)
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fillPaint)

            // Draw faint radial guide spokes.
            strokePaint.color = Theme.withAlpha(th.textDim, 85)
            strokePaint.strokeWidth = dp(1.2f)
            for ((ix, iy) in itemPositions) {
                canvas.drawLine(dotX, dotY, ix, iy, strokePaint)
            }

            // Draw option bubbles.
            val baseR = itemRadius()
            for (i in options.indices) {
                val opt = options[i]
                val (ix, iy) = itemPositions.getOrNull(i) ?: continue
                val hovered = i == hoveredIndex
                val r = if (hovered) baseR + dp(5f) else baseR
                val bgColor = when {
                    hovered -> opt.activeColor ?: th.accent
                    opt.active -> opt.activeColor ?: th.accent
                    else -> Theme.withAlpha(th.panel, 238)
                }
                val borderColor = when {
                    hovered -> Color.WHITE
                    opt.active -> opt.activeColor ?: th.accent
                    else -> opt.badgeColor ?: th.separator()
                }
                val fgColor = if (hovered || opt.active) Theme.contrastText(bgColor) else th.text

                // Subtle drop shadow
                fillPaint.color = Theme.withAlpha(Color.BLACK, if (hovered) 120 else 80)
                canvas.drawCircle(ix, iy + dp(2f), r, fillPaint)

                // Bubble body
                fillPaint.color = bgColor
                canvas.drawCircle(ix, iy, r, fillPaint)

                strokePaint.color = borderColor
                strokePaint.strokeWidth = if (hovered) dp(2.4f) else dp(1.4f)
                canvas.drawCircle(ix, iy, r, strokePaint)

                // Label
                textPaint.color = fgColor
                textPaint.textSize = spPx(if (opt.label.length <= 4) 11f else 9.5f)
                val fm = textPaint.fontMetrics
                val ty = iy - (fm.ascent + fm.descent) / 2f
                canvas.drawText(opt.label, ix, ty, textPaint)
            }
        }

        // Floating anchor dot.
        val r = dotRadius()
        // Outer soft shadow
        fillPaint.color = Theme.withAlpha(Color.BLACK, 110)
        canvas.drawCircle(dotX, dotY + dp(2.5f), r, fillPaint)

        // Translucent dark ring body
        fillPaint.color = Theme.withAlpha(th.panel, if (isExpanded) 245 else 210)
        canvas.drawCircle(dotX, dotY, r, fillPaint)

        // Colored perimeter ring
        strokePaint.color = if (isExpanded) Color.WHITE else accent
        strokePaint.strokeWidth = if (isExpanded) dp(2.5f) else dp(2f)
        canvas.drawCircle(dotX, dotY, r - dp(1f), strokePaint)

        if (dotLabel.isNotEmpty()) {
            textPaint.color = th.text
            textPaint.textSize = spPx(15.5f)
            val fm = textPaint.fontMetrics
            canvas.drawText(dotLabel, dotX, dotY - (fm.ascent + fm.descent) / 2f, textPaint)
        } else {
            // Crisp glowing center dot
            fillPaint.color = Theme.withAlpha(accent, 90)
            canvas.drawCircle(dotX, dotY, dp(10.5f), fillPaint)
            fillPaint.color = accent
            canvas.drawCircle(dotX, dotY, dp(6.5f), fillPaint)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!hasInitialPos) return false
        val x = event.x
        val y = event.y

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val dist = hypot((x - dotX).toDouble(), (y - dotY).toDouble()).toFloat()
                if (isExpanded && !holdOpened) {
                    val idx = hitItemIndex(x, y, generous = false)
                    if (idx >= 0) {
                        val chosen = options[idx]
                        isExpanded = false
                        hoveredIndex = -1
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        invalidate()
                        onSelect?.invoke(chosen)
                        return true
                    }
                    // Dismiss if tapped outside the open tap menu.
                    isExpanded = false
                    hoveredIndex = -1
                    invalidate()
                    return true
                }

                if (dist <= dotRadius() + dp(12f)) {
                    isDown = true
                    isDragging = false
                    downX = x
                    downY = y
                    handler.removeCallbacks(longPressRunnable)
                    handler.postDelayed(longPressRunnable, HOLD_DELAY_MS)
                    return true
                }
                return false
            }

            MotionEvent.ACTION_MOVE -> {
                if (!isDown) return false
                if (isExpanded && holdOpened) {
                    val idx = hitItemIndex(x, y, generous = true)
                    if (idx != hoveredIndex) {
                        hoveredIndex = idx
                        if (idx >= 0) {
                            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                        invalidate()
                    }
                    return true
                }

                val moved = hypot((x - downX).toDouble(), (y - downY).toDouble()).toFloat()
                if (!isDragging && moved > touchSlop) {
                    isDragging = true
                    handler.removeCallbacks(longPressRunnable)
                }
                if (isDragging) {
                    val minX = dotRadius() + dp(4f)
                    val maxX = (width - dotRadius() - dp(4f)).coerceAtLeast(minX)
                    val minY = dotRadius() + dp(4f)
                    val maxY = (height - dotRadius() - dp(4f)).coerceAtLeast(minY)
                    dotX = x.coerceIn(minX, maxX)
                    dotY = y.coerceIn(minY, maxY)
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(longPressRunnable)
                if (!isDown) return false
                val wasExpandedHold = isExpanded && holdOpened
                val wasDragging = isDragging
                val selectedIdx = hoveredIndex

                isDown = false
                isDragging = false
                holdOpened = false

                if (wasExpandedHold) {
                    isExpanded = false
                    hoveredIndex = -1
                    invalidate()
                    if (event.actionMasked == MotionEvent.ACTION_UP && selectedIdx in options.indices) {
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        onSelect?.invoke(options[selectedIdx])
                    }
                    return true
                }

                if (wasDragging) {
                    if (width > 0 && height > 0) {
                        onPositionChanged?.invoke(dotX / width.toFloat(), dotY / height.toFloat())
                    }
                    return true
                }

                // Quick tap toggles the fan open so tapping works too.
                if (event.actionMasked == MotionEvent.ACTION_UP && options.isNotEmpty()) {
                    isExpanded = !isExpanded
                    hoveredIndex = -1
                    if (isExpanded) computeItemPositions()
                    invalidate()
                }
                return true
            }
        }
        return false
    }

    companion object {
        private const val HOLD_DELAY_MS = 180L
    }
}
