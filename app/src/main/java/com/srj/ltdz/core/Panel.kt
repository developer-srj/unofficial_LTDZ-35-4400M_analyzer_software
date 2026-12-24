package com.srj.ltdz.core

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

object Panel {
    const val MIN_MHZ: Double = 35.0
    const val MAX_MHZ: Double = 4400.0
    const val MIN_SPAN_MHZ: Double = 0.1

    fun roundLevel(v: Double): Float = ((v * 1000.0).roundToLong() / 1000.0).toFloat()

    fun formatLevel(v: Double): String {
        val rounded = (v * 1000.0).roundToLong() / 1000.0
        val asLong = rounded.toLong()
        return if (rounded == asLong.toDouble()) asLong.toString() else rounded.toString()
    }

    fun knobStep(field: Field, range: FreqRange, scaleDiv: Float): Double = when (field) {
        Field.CENTER, Field.START, Field.STOP -> max(range.span() / 100.0, 0.01)
        Field.SPAN -> range.span() * 0.05
        Field.POINTS -> 10.0
        Field.REF_LEVEL, Field.SCALE_DIV -> scaleDiv.toDouble()
        Field.GEN_FREQ -> 1.0
    }
}

enum class Menu(val labelKey: String) {
    FREQ("FREQ"),
    SPAN("SPAN"),
    AMPT("AMPT"),
    SWEEP("SWEEP"),
    TRACE("TRACE"),
    MARKER("MARKER"),
    PEAK("PEAK"),
    GEN("GEN"),
    SYSTEM("SYSTEM");
}

enum class Field(val labelKey: String, val isFrequency: Boolean) {
    CENTER("Center", true),
    SPAN("Span", true),
    START("Start freq", true),
    STOP("Stop freq", true),
    POINTS("Points", false),
    REF_LEVEL("Ref level", false),
    SCALE_DIV("Scale/div", false),
    GEN_FREQ("Generator freq", true);
}

enum class FreqUnit {
    GHZ,
    MHZ,
    KHZ,
    NONE,
}

data class FreqRange(val start: Double, val stop: Double) {
    fun center(): Double = (start + stop) / 2.0
    fun span(): Double = stop - start

    fun withCenter(newCenter: Double): FreqRange {
        val c = newCenter.coerceIn(
            Panel.MIN_MHZ + Panel.MIN_SPAN_MHZ / 2.0,
            Panel.MAX_MHZ - Panel.MIN_SPAN_MHZ / 2.0,
        )
        val half = min(min(span() / 2.0, c - Panel.MIN_MHZ), Panel.MAX_MHZ - c)
        return FreqRange(c - half, c + half)
    }

    fun withSpan(newSpan: Double): FreqRange {
        val s = newSpan.coerceIn(Panel.MIN_SPAN_MHZ, Panel.MAX_MHZ - Panel.MIN_MHZ)
        val c = center()
        val st = (c - s / 2.0).coerceIn(Panel.MIN_MHZ, Panel.MAX_MHZ - s)
        return FreqRange(st, st + s)
    }

    fun withStart(newStart: Double): FreqRange =
        FreqRange(newStart.coerceIn(Panel.MIN_MHZ, stop - Panel.MIN_SPAN_MHZ), stop)

    fun withStop(newStop: Double): FreqRange =
        FreqRange(start, newStop.coerceIn(start + Panel.MIN_SPAN_MHZ, Panel.MAX_MHZ))
}

class Entry(val field: Field, var text: String = "") {
    fun push(c: Char) {
        val ok = when (c) {
            in '0'..'9' -> true
            '.' -> !text.contains('.')
            '-' -> text.isEmpty()
            else -> false
        }
        if (ok && text.length < 12) {
            text += c
        }
    }

    fun backspace() {
        if (text.isNotEmpty()) {
            text = text.dropLast(1)
        }
    }

    fun value(unit: FreqUnit): Double? {
        val n = text.toDoubleOrNull() ?: return null
        return if (field.isFrequency) {
            when (unit) {
                FreqUnit.GHZ -> n * 1000.0
                FreqUnit.KHZ -> n / 1000.0
                FreqUnit.MHZ, FreqUnit.NONE -> n
            }
        } else {
            n
        }
    }
}
