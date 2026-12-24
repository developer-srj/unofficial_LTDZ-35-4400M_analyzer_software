package com.srj.ltdz.core

import java.util.Locale
import kotlin.math.min

/**
 * Conversion of raw detector counts to dBm: raw = countsPerDb * dBm + rawAt0Dbm.
 */
data class Calibration(
    val countsPerDb: Double,
    val rawAt0Dbm: Double,
    val minRaw: Double,
    val maxRaw: Double,
    val minFreqHz: Long,
    val maxFreqHz: Long,
) {
    fun rawToDbm(raw: Double): Double = (raw - rawAt0Dbm) / countsPerDb

    fun dbmToRaw(dbm: Double): Double = dbm * countsPerDb + rawAt0Dbm

    fun isTrusted(raw: Double, freqHz: Long): Boolean =
        raw in minRaw..maxRaw && freqHz in minFreqHz..maxFreqHz

    fun toToml(): String = buildString {
        appendLine("counts_per_db = $countsPerDb")
        appendLine("raw_at_0_dbm = $rawAt0Dbm")
        appendLine("min_raw = $minRaw")
        appendLine("max_raw = $maxRaw")
        appendLine("min_freq_hz = $minFreqHz")
        appendLine("max_freq_hz = $maxFreqHz")
    }

    companion object {
        private const val FLOOR_MARGIN = 10.0

        /** Built-in reference scale taken from the reference LTDZ board. */
        fun standard(): Calibration = Calibration(
            countsPerDb = 5.30,
            rawAt0Dbm = 455.67,
            minRaw = 140.0,
            maxRaw = 500.0,
            minFreqHz = 35_000_000L,
            maxFreqHz = 4_400_000_000L,
        )

        fun fromToml(text: String): Calibration? {
            val map = HashMap<String, String>()
            for (rawLine in text.lineSequence()) {
                val line = rawLine.substringBefore('#').trim()
                if (line.isEmpty()) continue
                val eq = line.indexOf('=')
                if (eq <= 0) continue
                val key = line.substring(0, eq).trim()
                val value = line.substring(eq + 1).trim().replace("_", "")
                map[key] = value
            }
            val cpd = map["counts_per_db"]?.toDoubleOrNull() ?: return null
            val r0 = map["raw_at_0_dbm"]?.toDoubleOrNull() ?: return null
            val minR = map["min_raw"]?.toDoubleOrNull() ?: return null
            val maxR = map["max_raw"]?.toDoubleOrNull() ?: return null
            val minF = map["min_freq_hz"]?.toLongOrNull() ?: return null
            val maxF = map["max_freq_hz"]?.toLongOrNull() ?: return null
            if (cpd <= 0.0 || minR > maxR || minF > maxF) return null
            return Calibration(cpd, r0, minR, maxR, minF, maxF)
        }

        fun fit(
            points: List<Pair<Double, Double>>,
            minFreqHz: Long,
            maxFreqHz: Long,
        ): Result<Calibration> {
            val floor = points.minOfOrNull { it.second } ?: Double.MAX_VALUE
            val used = points.filter { it.second > floor + FLOOR_MARGIN }
            if (used.size < 3) {
                return Result.failure(IllegalArgumentException("need at least three readings above the noise floor"))
            }
            val n = used.size.toDouble()
            val meanX = used.sumOf { it.first } / n
            val meanY = used.sumOf { it.second } / n
            val sxx = used.sumOf { val d = it.first - meanX; d * d }
            val sxy = used.sumOf { (it.first - meanX) * (it.second - meanY) }
            val lo = used.minOf { it.first }
            val hi = used.maxOf { it.first }
            if (sxx == 0.0 || hi - lo < 10.0 || sxy <= 0.0) {
                return Result.failure(IllegalArgumentException("the readings must cover at least 10 dB and rise with the level"))
            }
            val slope = sxy / sxx
            return Result.success(
                Calibration(
                    countsPerDb = slope,
                    rawAt0Dbm = meanY - slope * meanX,
                    minRaw = used.minOf { it.second },
                    maxRaw = used.maxOf { it.second },
                    minFreqHz = minFreqHz,
                    maxFreqHz = maxFreqHz,
                )
            )
        }

        fun parseLadder(text: String): List<Pair<Double, Double>> =
            text.lineSequence().mapNotNull { rawLine ->
                val line = rawLine.trim()
                if (line.isEmpty() || line.startsWith("#")) return@mapNotNull null
                val comma = line.indexOf(',')
                if (comma < 0) return@mapNotNull null
                val a = line.substring(0, comma).trim().toDoubleOrNull() ?: return@mapNotNull null
                val b = line.substring(comma + 1).trim().toDoubleOrNull() ?: return@mapNotNull null
                a to b
            }.toList()

        fun formatStep(step: Float): String {
            val formatted = String.format(Locale.US, "%.3f", step)
                .trimEnd('0')
                .trimEnd('.')
            return if (formatted == "-0") "0" else formatted
        }
    }
}
