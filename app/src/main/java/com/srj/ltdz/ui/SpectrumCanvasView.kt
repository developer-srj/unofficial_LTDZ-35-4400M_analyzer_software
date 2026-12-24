package com.srj.ltdz.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.util.TypedValue
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import com.srj.ltdz.core.Calibration
import com.srj.ltdz.core.Scale
import com.srj.ltdz.core.Theme
import com.srj.ltdz.core.ThemeId
import com.srj.ltdz.core.Trace
import com.srj.ltdz.core.Translator
import com.srj.ltdz.core.ViewStyle
import java.util.ArrayDeque
import java.util.Locale

/**
 * Custom Canvas view reproducing all four LTDZ-35-4400M spectrum styles (Bench, Classic,
 * Instrument, Modern) and the Generator live-reading screen pixel-for-pixel.
 */
class SpectrumCanvasView(context: Context) : View(context) {
    private val density = context.resources.displayMetrics.density
    private val displayMetrics = context.resources.displayMetrics

    var theme: Theme = ThemeId.DARK.theme()
    var style: ViewStyle = ViewStyle.CLASSIC
    var translator: Translator = Translator(emptyMap())
    var rawTrace: Trace? = null
    var calibration: Calibration? = null
    var scale: Scale? = null
    var showMaxHold: Boolean = false
    var showMinHold: Boolean = false
    var averaging: Int = 4
    var sweepSecs: Float? = null
    var markerIndex: Int? = null
    var generatorOn: Boolean = false
    var generatorFreqMhz: Double = 100.0
    var readings: ArrayDeque<Int> = ArrayDeque()
    var onPinchZoom: ((scaleFactor: Float, focusFraction: Float) -> Unit)? = null

    private var touchX: Float? = null
    private var isScaling = false
    private var lastPlotRect = RectF()

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                isScaling = true
                touchX = null
                invalidate()
                return onPinchZoom != null && !generatorOn
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val cb = onPinchZoom ?: return false
                if (generatorOn) return false
                val factor = detector.scaleFactor
                if (factor.isFinite() && factor > 0.01f && factor < 100f) {
                    val plotW = if (lastPlotRect.width() > 1f) lastPlotRect.width() else width.toFloat().coerceAtLeast(1f)
                    val plotLeft = if (lastPlotRect.width() > 1f) lastPlotRect.left else 0f
                    val focus = ((detector.focusX - plotLeft) / plotW).coerceIn(0f, 1f)
                    cb(factor, focus)
                }
                return true
            }

            override fun onScaleEnd(detector: ScaleGestureDetector) {
                isScaling = false
            }
        },
    )
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.style = Paint.Style.FILL
    }
    private val linePath = Path()
    private val polyPath = Path()

    private fun dp(v: Float): Float = v * density
    private fun spPx(v: Float): Float = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, displayMetrics)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val th = theme
        canvas.drawColor(th.background)

        if (generatorOn) {
            drawGenerator(canvas, th)
            return
        }

        val raw = rawTrace
        if (raw == null) {
            textPaint.typeface = Typeface.DEFAULT
            textPaint.textSize = spPx(13f)
            textPaint.color = th.textDim
            textPaint.textAlign = Paint.Align.CENTER
            val fm = textPaint.fontMetrics
            val cy = height / 2f - (fm.ascent + fm.descent) / 2f
            canvas.drawText(translator.tr("Waiting for the first sweep"), width / 2f, cy, textPaint)
            return
        }
        if (raw.filledCount() == 0) return

        val cal = calibration
        val shown = cal?.let { c -> raw.mapped { v -> c.rawToDbm(v.toDouble()).toFloat() } } ?: raw
        val activeScale = scale ?: return

        when (style) {
            ViewStyle.BENCH -> drawBench(canvas, shown, raw, cal, activeScale, th)
            ViewStyle.CLASSIC -> drawClassic(canvas, shown, raw, cal, activeScale, th)
            ViewStyle.INSTRUMENT -> drawInstrument(canvas, shown, raw, cal, activeScale, th)
            ViewStyle.MODERN -> drawModern(canvas, shown, raw, cal, activeScale, th)
        }
    }

    private fun headerText(shown: Trace, cal: Calibration?, s: Scale): String {
        val avg = if (averaging <= 1) translator.tr("Off") else averaging.toString()
        val time = sweepSecs?.let { String.format(Locale.US, "%.2f", it) } ?: "-"
        val unit = if (cal != null) " dBm" else ""
        val divUnit = if (cal != null) " dB" else ""
        var text = translator.trArgs(
            "Ref {ref} · {div}/div · Avg {avg} · Sweep {time} s",
            "ref" to String.format(Locale.US, "%.0f%s", s.top, unit),
            "div" to "${Calibration.formatStep(s.perDiv)}$divUnit",
            "avg" to avg,
            "time" to time,
        )
        if (isApproximate(shown, cal)) {
            text += " · " + translator.tr("approximate dBm")
        }
        return text
    }

    private fun isApproximate(shown: Trace, cal: Calibration?): Boolean {
        if (cal == null || shown.freqMhz.isEmpty()) return false
        val lo = shown.freqMhz.first() * 1e6
        val hi = shown.freqMhz.last() * 1e6
        return lo < cal.minFreqHz.toDouble() || hi > cal.maxFreqHz.toDouble()
    }

    private fun footerText(shown: Trace): String {
        val first = shown.freqMhz.firstOrNull() ?: 0.0
        val last = shown.freqMhz.lastOrNull() ?: 0.0
        return translator.trArgs(
            "CF {cf} MHz · {points} pts · Span {span} MHz",
            "cf" to String.format(Locale.US, "%.2f", (first + last) / 2.0),
            "points" to shown.total().toString(),
            "span" to String.format(Locale.US, "%.2f", last - first),
        )
    }

    private fun readout(shown: Trace, raw: Trace, cal: Calibration?, index: Int): String {
        val mhz = shown.freqMhz[index]
        val level = shown.levelAt(index)
        return if (cal != null) {
            val rawVal = raw.levelAt(index).toDouble()
            val mark = if (cal.isTrusted(rawVal, (mhz * 1e6).toLong())) "" else "~"
            String.format(Locale.US, "%.2f MHz  %s%.1f dBm", mhz, mark, level)
        } else {
            String.format(Locale.US, "%.2f MHz  %.0f", mhz, level)
        }
    }

    private fun xOf(rect: RectF, trace: Trace, i: Int): Float {
        val total = trace.total().coerceAtLeast(2)
        return rect.left + rect.width() * i.toFloat() / (total - 1).toFloat()
    }

    private fun yOf(rect: RectF, s: Scale, v: Float): Float {
        val t = (v - s.bottom()) / (s.top - s.bottom())
        return (rect.bottom - rect.height() * t).coerceIn(rect.top, rect.bottom)
    }

    private fun indexAt(rect: RectF, trace: Trace, x: Float): Int? {
        val measured = trace.filledCount()
        if (measured == 0 || rect.width() <= 0f) return null
        val total = trace.total().coerceAtLeast(2)
        val t = ((x - rect.left) / rect.width()).coerceIn(0f, 1f)
        return kotlin.math.round(t * (total - 1).toFloat()).toInt().coerceIn(0, measured - 1)
    }

    private fun touchedIndex(rect: RectF, trace: Trace): Int? {
        val tx = touchX ?: return null
        if (tx < rect.left || tx > rect.right) return null
        return indexAt(rect, trace, tx)
    }

    private fun drawGrid(canvas: Canvas, rect: RectF, majorColor: Int, minorColor: Int?) {
        if (minorColor != null) {
            strokePaint.color = minorColor
            strokePaint.strokeWidth = dp(0.7f)
            for (row in 0 until ROWS) {
                for (k in 1 until 5) {
                    val y = rect.top + rect.height() * (row + k / 5f) / ROWS
                    canvas.drawLine(rect.left, y, rect.right, y, strokePaint)
                }
            }
            for (col in 0 until COLUMNS) {
                for (k in 1 until 5) {
                    val x = rect.left + rect.width() * (col + k / 5f) / COLUMNS
                    canvas.drawLine(x, rect.top, x, rect.bottom, strokePaint)
                }
            }
        }
        strokePaint.color = majorColor
        strokePaint.strokeWidth = dp(1f)
        for (row in 0..ROWS) {
            val y = rect.top + rect.height() * row / ROWS
            canvas.drawLine(rect.left, y, rect.right, y, strokePaint)
        }
        for (col in 0..COLUMNS) {
            val x = rect.left + rect.width() * col / COLUMNS
            canvas.drawLine(x, rect.top, x, rect.bottom, strokePaint)
        }
    }

    private fun drawYLabels(canvas: Canvas, rect: RectF, s: Scale, inside: Boolean, color: Int, textSize: Float) {
        textPaint.color = color
        textPaint.textSize = textSize
        val fm = textPaint.fontMetrics
        val vOffset = -(fm.ascent + fm.descent) / 2f
        for (row in 0..ROWS) {
            if (inside && row == ROWS) continue
            val value = s.top - s.perDiv * row
            val y = rect.top + rect.height() * row / ROWS
            if (inside) {
                textPaint.textAlign = Paint.Align.LEFT
                canvas.drawText(Calibration.formatStep(value), rect.left + dp(4f), y + dp(8f) + vOffset, textPaint)
            } else {
                textPaint.textAlign = Paint.Align.RIGHT
                canvas.drawText(Calibration.formatStep(value), rect.left - dp(5f), y + vOffset, textPaint)
            }
        }
    }

    private fun drawXLabels(canvas: Canvas, rect: RectF, trace: Trace, color: Int, textSize: Float) {
        if (trace.freqMhz.isEmpty()) return
        val first = trace.freqMhz.first()
        val last = trace.freqMhz.last()
        val decimals = if (last - first < 100.0) 1 else 0
        textPaint.color = color
        textPaint.textSize = textSize
        textPaint.textAlign = Paint.Align.CENTER
        val y = rect.bottom + dp(4f) - textPaint.fontMetrics.ascent
        for (col in 0..COLUMNS step 2) {
            val x = rect.left + rect.width() * col / COLUMNS
            val value = first + (last - first) * col / COLUMNS
            canvas.drawText(String.format(Locale.US, "%.${decimals}f", value), x, y, textPaint)
        }
    }

    private fun drawTraceLine(
        canvas: Canvas,
        rect: RectF,
        trace: Trace,
        s: Scale,
        selector: (Int) -> Float,
        color: Int,
        widthDp: Float,
    ) {
        val count = trace.filledCount()
        if (count < 2) return
        linePath.reset()
        for (i in 0 until count) {
            val x = xOf(rect, trace, i)
            val y = yOf(rect, s, selector(i))
            if (i == 0) linePath.moveTo(x, y) else linePath.lineTo(x, y)
        }
        strokePaint.color = color
        strokePaint.strokeWidth = dp(widthDp)
        canvas.drawPath(linePath, strokePaint)
    }

    private fun drawSweepCursor(canvas: Canvas, rect: RectF, trace: Trace, color: Int) {
        val c = trace.cursor() ?: return
        val x = xOf(rect, trace, c)
        strokePaint.color = color
        strokePaint.strokeWidth = dp(1f)
        canvas.drawLine(x, rect.top, x, rect.bottom, strokePaint)
    }

    private fun drawMarker(
        canvas: Canvas,
        rect: RectF,
        trace: Trace,
        s: Scale,
        index: Int,
        color: Int,
        label: String,
        textSize: Float,
        typeface: Typeface,
    ) {
        if (index !in 0 until trace.filledCount()) return
        val px = xOf(rect, trace, index)
        val py = yOf(rect, s, trace.levelAt(index))
        polyPath.reset()
        polyPath.moveTo(px, py - dp(2.5f))
        polyPath.lineTo(px - dp(4.5f), py - dp(10.5f))
        polyPath.lineTo(px + dp(4.5f), py - dp(10.5f))
        polyPath.close()
        fillPaint.color = color
        canvas.drawPath(polyPath, fillPaint)

        if (label.isNotEmpty()) {
            val right = px > rect.right - dp(125f)
            textPaint.typeface = typeface
            textPaint.textSize = textSize
            textPaint.color = color
            textPaint.textAlign = if (right) Paint.Align.RIGHT else Paint.Align.LEFT
            val dx = if (right) -dp(7f) else dp(7f)
            val ly = (py - dp(16f)).coerceAtLeast(rect.top + dp(9f))
            val fm = textPaint.fontMetrics
            canvas.drawText(label, px + dx, ly - (fm.ascent + fm.descent) / 2f, textPaint)
        }
    }

    private fun drawBench(
        canvas: Canvas,
        shown: Trace,
        raw: Trace,
        cal: Calibration?,
        s: Scale,
        th: Theme,
    ) {
        val barH = dp(20f)
        val header = RectF(0f, 0f, width.toFloat(), barH)
        val footer = RectF(0f, height - barH, width.toFloat(), height.toFloat())
        fillPaint.color = th.panel
        canvas.drawRect(header, fillPaint)
        canvas.drawRect(footer, fillPaint)

        val fontSize = spPx(11.5f)
        textPaint.typeface = Typeface.DEFAULT
        textPaint.textSize = fontSize
        textPaint.color = th.text
        textPaint.textAlign = Paint.Align.LEFT
        val vOff = -(textPaint.fontMetrics.ascent + textPaint.fontMetrics.descent) / 2f
        canvas.drawText(headerText(shown, cal, s), dp(8f), header.centerY() + vOff, textPaint)
        canvas.drawText(footerText(shown), dp(8f), footer.centerY() + vOff, textPaint)

        val rect = RectF(dp(6f), header.bottom + dp(6f), width - dp(6f), footer.top - dp(6f))
        lastPlotRect.set(rect)
        if (rect.width() < dp(40f) || rect.height() < dp(40f)) return

        drawGrid(canvas, rect, th.grid, null)
        strokePaint.color = th.axis
        strokePaint.strokeWidth = dp(1f)
        canvas.drawRect(rect, strokePaint)
        drawYLabels(canvas, rect, s, true, th.textDim, fontSize)

        if (showMinHold) drawTraceLine(canvas, rect, shown, s, { shown.minHoldAt(it) }, th.traceSecondary, 1.0f)
        if (showMaxHold) drawTraceLine(canvas, rect, shown, s, { shown.maxHoldAt(it) }, th.marker, 1.0f)
        drawTraceLine(canvas, rect, shown, s, { shown.levelAt(it) }, th.trace, 1.3f)
        drawSweepCursor(canvas, rect, shown, th.axis)

        val m = touchedIndex(rect, shown) ?: markerIndex ?: shown.peaks(1, 5).firstOrNull()
        if (m != null) {
            drawMarker(canvas, rect, shown, s, m, th.marker, "M1  ${readout(shown, raw, cal, m)}", fontSize, Typeface.DEFAULT)
        }
    }

    private fun drawClassic(
        canvas: Canvas,
        shown: Trace,
        raw: Trace,
        cal: Calibration?,
        s: Scale,
        th: Theme,
    ) {
        val rect = RectF(dp(44f), dp(24f), width - dp(18f), height - dp(22f))
        lastPlotRect.set(rect)
        if (rect.width() < dp(40f) || rect.height() < dp(40f)) return

        val fontSize = spPx(11f)
        drawGrid(canvas, rect, th.axis, Theme.withAlpha(th.grid, 140))
        textPaint.typeface = Typeface.DEFAULT
        drawYLabels(canvas, rect, s, false, th.textDim, fontSize)
        drawXLabels(canvas, rect, shown, th.textDim, fontSize)

        textPaint.color = th.textDim
        textPaint.textSize = fontSize
        textPaint.textAlign = Paint.Align.LEFT
        val headerY = dp(12f) - (textPaint.fontMetrics.ascent + textPaint.fontMetrics.descent) / 2f
        canvas.drawText(headerText(shown, cal, s), rect.left, headerY, textPaint)

        if (showMinHold) drawTraceLine(canvas, rect, shown, s, { shown.minHoldAt(it) }, th.traceSecondary, 1.0f)
        if (showMaxHold) drawTraceLine(canvas, rect, shown, s, { shown.maxHoldAt(it) }, th.marker, 1.0f)
        drawTraceLine(canvas, rect, shown, s, { shown.levelAt(it) }, th.trace, 1.4f)
        drawSweepCursor(canvas, rect, shown, th.axis)

        markerIndex?.let { m ->
            drawMarker(canvas, rect, shown, s, m, th.marker, "M1  ${readout(shown, raw, cal, m)}", fontSize, Typeface.DEFAULT)
        }

        touchedIndex(rect, shown)?.let { i ->
            val x = xOf(rect, shown, i)
            val y = yOf(rect, s, shown.levelAt(i))
            strokePaint.color = Theme.withAlpha(th.text, 150)
            strokePaint.strokeWidth = dp(1f)
            canvas.drawLine(x, rect.top, x, rect.bottom, strokePaint)
            canvas.drawLine(rect.left, y, rect.right, y, strokePaint)

            textPaint.typeface = Typeface.MONOSPACE
            textPaint.textSize = spPx(10.5f)
            textPaint.color = th.text
            textPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText(readout(shown, raw, cal, i), rect.right - dp(4f), headerY, textPaint)
        }
    }

    private fun drawInstrument(
        canvas: Canvas,
        shown: Trace,
        raw: Trace,
        cal: Calibration?,
        s: Scale,
        th: Theme,
    ) {
        val rect = RectF(dp(12f), dp(24f), width - dp(12f), height - dp(24f))
        lastPlotRect.set(rect)
        if (rect.width() < dp(40f) || rect.height() < dp(40f)) return

        drawGrid(canvas, rect, th.grid, null)

        // Fine ticks on center horizontal line.
        val midY = rect.centerY()
        strokePaint.color = th.axis
        strokePaint.strokeWidth = dp(1f)
        for (t in 0..50) {
            val x = rect.left + rect.width() * t / 50f
            canvas.drawLine(x, midY - dp(3f), x, midY + dp(3f), strokePaint)
        }

        val fontSize = spPx(11f)
        val smallSize = spPx(10f)
        textPaint.typeface = Typeface.MONOSPACE
        drawYLabels(canvas, rect, s, true, th.textDim, smallSize)

        val fm = textPaint.fontMetrics
        val vOff = -(fm.ascent + fm.descent) / 2f
        textPaint.color = th.textDim
        textPaint.textSize = fontSize
        textPaint.textAlign = Paint.Align.LEFT
        canvas.drawText(headerText(shown, cal, s).uppercase(Locale.US), rect.left, dp(12f) + vOff, textPaint)

        val first = shown.freqMhz.firstOrNull() ?: 0.0
        val last = shown.freqMhz.lastOrNull() ?: 0.0
        val footY = height - dp(11f) + vOff
        textPaint.textAlign = Paint.Align.LEFT
        canvas.drawText(String.format(Locale.US, "START %.2f MHz", first), rect.left, footY, textPaint)
        textPaint.textAlign = Paint.Align.CENTER
        canvas.drawText(String.format(Locale.US, "CF %.2f MHz", (first + last) / 2.0), rect.centerX(), footY, textPaint)
        textPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText(String.format(Locale.US, "STOP %.2f MHz", last), rect.right, footY, textPaint)

        if (showMinHold) drawTraceLine(canvas, rect, shown, s, { shown.minHoldAt(it) }, Theme.withAlpha(th.traceSecondary, 170), 1.0f)
        if (showMaxHold) drawTraceLine(canvas, rect, shown, s, { shown.maxHoldAt(it) }, Theme.withAlpha(th.marker, 170), 1.0f)

        // Glowing trace.
        drawTraceLine(canvas, rect, shown, s, { shown.levelAt(it) }, Theme.withAlpha(th.trace, 50), 4.0f)
        drawTraceLine(canvas, rect, shown, s, { shown.levelAt(it) }, th.trace, 1.4f)
        drawSweepCursor(canvas, rect, shown, th.axis)

        val markers = if (markerIndex != null) listOf(markerIndex!!) else shown.peaks(3, 5)
        for ((n, p) in markers.withIndex()) {
            drawMarker(canvas, rect, shown, s, p, th.marker, "M${n + 1}", fontSize, Typeface.MONOSPACE)
            textPaint.typeface = Typeface.MONOSPACE
            textPaint.textSize = smallSize
            textPaint.color = th.marker
            textPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText(
                "M${n + 1} ${readout(shown, raw, cal, p)}",
                rect.right - dp(4f),
                dp(12f) + dp(11f) * n + vOff,
                textPaint,
            )
        }

        touchedIndex(rect, shown)?.let { i ->
            val x = xOf(rect, shown, i)
            strokePaint.color = Theme.withAlpha(th.text, 120)
            strokePaint.strokeWidth = dp(1f)
            canvas.drawLine(x, rect.top, x, rect.bottom, strokePaint)
            textPaint.typeface = Typeface.MONOSPACE
            textPaint.textSize = smallSize
            textPaint.color = th.text
            textPaint.textAlign = Paint.Align.LEFT
            canvas.drawText(readout(shown, raw, cal, i), rect.left + dp(4f), rect.bottom - dp(6f), textPaint)
        }
    }

    private fun drawModern(
        canvas: Canvas,
        shown: Trace,
        raw: Trace,
        cal: Calibration?,
        s: Scale,
        th: Theme,
    ) {
        val rect = RectF(dp(44f), dp(12f), width - dp(18f), height - dp(22f))
        lastPlotRect.set(rect)
        if (rect.width() < dp(40f) || rect.height() < dp(40f)) return

        val fontSize = spPx(10f)
        drawGrid(canvas, rect, th.grid, null)
        textPaint.typeface = Typeface.DEFAULT
        drawYLabels(canvas, rect, s, false, th.textDim, fontSize)
        drawXLabels(canvas, rect, shown, th.textDim, fontSize)

        if (showMaxHold && shown.filledCount() >= 2) {
            polyPath.reset()
            val count = shown.filledCount()
            polyPath.moveTo(xOf(rect, shown, 0), rect.bottom)
            for (i in 0 until count) {
                polyPath.lineTo(xOf(rect, shown, i), yOf(rect, s, shown.maxHoldAt(i)))
            }
            polyPath.lineTo(xOf(rect, shown, count - 1), rect.bottom)
            polyPath.close()
            fillPaint.color = Theme.withAlpha(th.marker, 38)
            canvas.drawPath(polyPath, fillPaint)
            drawTraceLine(canvas, rect, shown, s, { shown.maxHoldAt(it) }, Theme.withAlpha(th.marker, 160), 1.0f)
        }
        if (showMinHold) drawTraceLine(canvas, rect, shown, s, { shown.minHoldAt(it) }, th.traceSecondary, 1.0f)
        drawTraceLine(canvas, rect, shown, s, { shown.levelAt(it) }, th.trace, 1.5f)
        drawSweepCursor(canvas, rect, shown, th.axis)

        markerIndex?.let { m ->
            drawMarker(canvas, rect, shown, s, m, th.marker, "M1  ${readout(shown, raw, cal, m)}", fontSize, Typeface.DEFAULT)
        }

        // Frequency of four strongest peaks above them.
        textPaint.typeface = Typeface.DEFAULT
        textPaint.textSize = fontSize
        textPaint.color = th.marker
        textPaint.textAlign = Paint.Align.CENTER
        for (p in shown.peaks(4, 5)) {
            val x = xOf(rect, shown, p)
            val y = (yOf(rect, s, shown.levelAt(p)) - dp(5f)).coerceAtLeast(rect.top + dp(10f))
            canvas.drawText(String.format(Locale.US, "%.1f", shown.freqMhz[p]), x, y, textPaint)
        }

        touchedIndex(rect, shown)?.let { i ->
            val x = xOf(rect, shown, i)
            val y = yOf(rect, s, shown.levelAt(i))
            strokePaint.color = Theme.withAlpha(th.textDim, 200)
            strokePaint.strokeWidth = dp(1f)
            canvas.drawLine(x, rect.top, x, rect.bottom, strokePaint)
            canvas.drawLine(rect.left, y, rect.right, y, strokePaint)

            val right = x > rect.right - dp(140f)
            textPaint.color = th.text
            textPaint.textAlign = if (right) Paint.Align.RIGHT else Paint.Align.LEFT
            canvas.drawText(readout(shown, raw, cal, i), x + if (right) -dp(7f) else dp(7f), rect.top + dp(12f), textPaint)
        }
    }

    private fun drawGenerator(canvas: Canvas, th: Theme) {
        val left = dp(18f)
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.typeface = Typeface.MONOSPACE
        textPaint.textSize = spPx(24f)
        textPaint.color = th.text
        canvas.drawText(
            String.format(Locale.US, "%s %.3f MHz", translator.tr("Generator"), generatorFreqMhz),
            left,
            dp(30f),
            textPaint,
        )

        val last = readings.peekLast()
        textPaint.textSize = spPx(15f)
        textPaint.color = th.trace
        canvas.drawText(
            "${translator.tr("Level (raw)")}: ${last?.toString() ?: "-"}",
            left,
            dp(56f),
            textPaint,
        )

        val lowSignal = last != null && last <= NOISE_LIMIT
        val hint = if (lowSignal) {
            translator.tr("No signal: check the cable from RF OUT to RF IN and that the output is on.")
        } else {
            translator.tr("The output works without S1; sweeps with the tracking source need S1 on.")
        }
        textPaint.typeface = Typeface.DEFAULT
        textPaint.textSize = spPx(11f)
        textPaint.color = if (lowSignal) th.marker else th.textDim
        canvas.drawText(hint, left, dp(76f), textPaint)

        val plot = RectF(dp(48f), dp(90f), width - dp(14f), height - dp(14f))
        if (plot.width() < dp(50f) || plot.height() < dp(40f) || readings.size < 2) return

        val values = readings.toList()
        val lo = values.minOrNull()!!.toFloat()
        val hi = values.maxOrNull()!!.toFloat()
        val genScale = Scale.fit(lo, hi, ROWS)

        strokePaint.color = th.grid
        strokePaint.strokeWidth = dp(1f)
        textPaint.color = th.textDim
        textPaint.textSize = spPx(10f)
        textPaint.textAlign = Paint.Align.RIGHT
        val vOff = -(textPaint.fontMetrics.ascent + textPaint.fontMetrics.descent) / 2f
        for (row in 0..ROWS) {
            val y = plot.top + plot.height() * row / ROWS
            canvas.drawLine(plot.left, y, plot.right, y, strokePaint)
            canvas.drawText(Calibration.formatStep(genScale.top - genScale.perDiv * row), plot.left - dp(5f), y + vOff, textPaint)
        }

        linePath.reset()
        val count = values.size
        for (i in 0 until count) {
            val x = plot.right - plot.width() * (count - 1 - i) / 299f
            val y = yOf(plot, genScale, values[i].toFloat())
            if (i == 0) linePath.moveTo(x, y) else linePath.lineTo(x, y)
        }
        strokePaint.color = th.trace
        strokePaint.strokeWidth = dp(1.5f)
        canvas.drawPath(linePath, strokePaint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (generatorOn) return false
        scaleDetector.onTouchEvent(event)
        if (scaleDetector.isInProgress || isScaling || event.pointerCount > 1) {
            touchX = null
            invalidate()
            return true
        }
        if (rawTrace == null) return onPinchZoom != null
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                touchX = event.x
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                touchX = null
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    companion object {
        const val ROWS = 8
        const val COLUMNS = 10
        private const val NOISE_LIMIT = 200
    }
}
