package com.srj.ltdz.core

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/**
 * Vertical scale of the plot: a reference level at the top and a fixed step
 * per division (1, 2 or 5 times a power of ten).
 */
data class Scale(
    val top: Float,
    val perDiv: Float,
    val rows: Int,
) {
    fun bottom(): Float = top - perDiv * rows.toFloat()

    fun follow(min: Float, max: Float): Scale {
        val height = perDiv * rows.toFloat()
        val inside = min >= bottom() && max <= top
        val usesEnough = (max - min) >= 0.4f * height
        return if (inside && usesEnough) this else fit(min, max, rows)
    }

    companion object {
        private val STEPS = floatArrayOf(1.0f, 2.0f, 5.0f, 10.0f)

        fun fit(min: Float, max: Float, rows: Int): Scale {
            val span = (max - min).coerceAtLeast(1.0f) * 1.2f
            val rawStep = span / rows.toFloat()
            val magnitude = 10.0f.pow(floor(log10(rawStep.toDouble())).toFloat())
            val perDiv = STEPS.map { it * magnitude }.firstOrNull { it >= rawStep } ?: (10.0f * magnitude)
            val top = ceil(((max + span * 0.05f) / perDiv).toDouble()).toFloat() * perDiv
            return Scale(top, perDiv, rows)
        }
    }
}
