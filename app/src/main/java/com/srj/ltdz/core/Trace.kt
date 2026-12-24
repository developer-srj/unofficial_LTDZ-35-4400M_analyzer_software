package com.srj.ltdz.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The trace shown on screen: progressive sweep fill with optional averaging,
 * max hold, and min hold.
 */
class Trace private constructor(
    val params: SweepParams,
    val freqMhz: DoubleArray,
    private val level: FloatArray,
    private val maxHoldArr: FloatArray,
    private val minHoldArr: FloatArray,
    private var filled: Int,
    private var cursorIdx: Int?,
) {
    constructor(params: SweepParams) : this(
        params = params,
        freqMhz = DoubleArray(params.points) { i -> params.freqAt(i).toDouble() / 1e6 },
        level = FloatArray(params.points),
        maxHoldArr = FloatArray(params.points) { -Float.MAX_VALUE },
        minHoldArr = FloatArray(params.points) { Float.MAX_VALUE },
        filled = 0,
        cursorIdx = null,
    )

    fun apply(offset: Int, samples: List<Sample>, averaging: Int) {
        val alpha = 1.0f / averaging.coerceAtLeast(1).toFloat()
        for (j in samples.indices) {
            val i = offset + j
            if (i >= level.size) break
            val v = samples[j].ch1.toFloat()
            maxHoldArr[i] = max(maxHoldArr[i], v)
            minHoldArr[i] = min(minHoldArr[i], v)
            if (i < filled) {
                level[i] += alpha * (v - level[i])
            } else {
                level[i] = v
            }
        }
        val end = (offset + samples.size).coerceAtMost(level.size)
        filled = max(filled, end)
        cursorIdx = if (end < level.size) end else null
    }

    fun mapped(transform: (Float) -> Float): Trace = Trace(
        params = params,
        freqMhz = freqMhz,
        level = FloatArray(level.size) { i -> if (i < filled) transform(level[i]) else 0f },
        maxHoldArr = FloatArray(maxHoldArr.size) { i -> if (i < filled) transform(maxHoldArr[i]) else -Float.MAX_VALUE },
        minHoldArr = FloatArray(minHoldArr.size) { i -> if (i < filled) transform(minHoldArr[i]) else Float.MAX_VALUE },
        filled = filled,
        cursorIdx = cursorIdx,
    )

    fun total(): Int = level.size

    fun filledCount(): Int = filled

    fun levelAt(i: Int): Float = level[i]

    fun maxHoldAt(i: Int): Float = maxHoldArr[i]

    fun minHoldAt(i: Int): Float = minHoldArr[i]

    fun cursor(): Int? = cursorIdx

    fun clearHold() {
        maxHoldArr.fill(-Float.MAX_VALUE)
        minHoldArr.fill(Float.MAX_VALUE)
        for (i in 0 until filled) {
            maxHoldArr[i] = level[i]
            minHoldArr[i] = level[i]
        }
    }

    fun range(): Pair<Float, Float>? {
        if (filled == 0) return null
        var lo = Float.MAX_VALUE
        var hi = -Float.MAX_VALUE
        for (i in 0 until filled) {
            val v = level[i]
            if (v < lo) lo = v
            if (v > hi) hi = v
        }
        return lo to hi
    }

    fun holdRange(includeMax: Boolean, includeMin: Boolean): Pair<Float, Float>? {
        val base = range() ?: return null
        var lo = base.first
        var hi = base.second
        if (includeMax) {
            for (i in 0 until filled) {
                if (maxHoldArr[i] > hi) hi = maxHoldArr[i]
            }
        }
        if (includeMin) {
            for (i in 0 until filled) {
                if (minHoldArr[i] < lo) lo = minHoldArr[i]
            }
        }
        return lo to hi
    }

    fun peak(): Int? {
        if (filled == 0) return null
        var best = 0
        for (i in 1 until filled) {
            if (level[i] > level[best]) best = i
        }
        return best
    }

    /** Up to `count` strongest local peaks, at least `neighbours` points apart. */
    fun peaks(count: Int, neighbours: Int): List<Int> {
        val (lo, hi) = range() ?: return emptyList()
        val floor = lo + 0.3f * (hi - lo)
        val candidates = ArrayList<Int>()
        for (i in 0 until filled) {
            val v = level[i]
            if (v < floor) continue
            val from = (i - neighbours).coerceAtLeast(0)
            val to = (i + neighbours + 1).coerceAtMost(filled)
            var isPeak = true
            for (k in from until to) {
                if (level[k] > v) {
                    isPeak = false
                    break
                }
            }
            if (isPeak) candidates.add(i)
        }
        candidates.sortWith { a, b -> level[b].compareTo(level[a]) }
        val out = ArrayList<Int>(count)
        for (c in candidates) {
            if (out.all { abs(it - c) > neighbours }) {
                out.add(c)
            }
            if (out.size == count) break
        }
        return out
    }
}
