package com.srj.ltdz.core

import java.io.Closeable
import java.io.IOException

/** Byte stream transport implemented by both USB serial drivers and the simulator. */
interface ByteTransport : Closeable {
    @Throws(IOException::class)
    fun read(buf: ByteArray, offset: Int = 0, length: Int = buf.size - offset, timeoutMs: Int = 500): Int

    @Throws(IOException::class)
    fun write(data: ByteArray, timeoutMs: Int = 500)

    @Throws(IOException::class)
    fun flush() {}

    @Throws(IOException::class)
    fun discardInput() {}
}

class ProtocolException(message: String) : Exception(message)

/**
 * Wire format of the LTDZ 35-4400M serial protocol.
 * Every command starts with 0x8F followed by ASCII text.
 * Frequencies on the wire are real Hz / 10.
 */
object Protocol {
    const val BAUD_RATE: Int = 57_600
    const val COMMAND_PREFIX: Byte = 0x8F.toByte()
    const val MIN_FREQ_HZ: Long = 35_000_000L
    const val MAX_FREQ_HZ: Long = 4_400_000_000L
    const val BYTES_PER_POINT: Int = 4
    const val FREQ_UNIT_HZ: Long = 10L
    const val STEP_WRAP_HZ: Long = 1_000_000L * FREQ_UNIT_HZ
    const val MAX_STEP_HZ: Long = STEP_WRAP_HZ - FREQ_UNIT_HZ
    const val SWEEP_FIELDS_LEN: Int = 24

    fun encodeSweep(params: SweepParams, delay: Int = 0): ByteArray {
        val clampedDelay = delay.coerceIn(0, 999)
        val text = String.format(
            java.util.Locale.US,
            "x%09d%08d%04d%03d",
            params.startHz / FREQ_UNIT_HZ,
            params.stepHz() / FREQ_UNIT_HZ,
            params.points,
            clampedDelay,
        )
        val ascii = text.toByteArray(Charsets.US_ASCII)
        val out = ByteArray(1 + ascii.size)
        out[0] = COMMAND_PREFIX
        System.arraycopy(ascii, 0, out, 1, ascii.size)
        return out
    }

    fun encodeFixedFrequency(freqHz: Long): ByteArray {
        val text = String.format(java.util.Locale.US, "f%09d", freqHz.coerceAtLeast(0L) / FREQ_UNIT_HZ)
        val ascii = text.toByteArray(Charsets.US_ASCII)
        val out = ByteArray(1 + ascii.size)
        out[0] = COMMAND_PREFIX
        System.arraycopy(ascii, 0, out, 1, ascii.size)
        return out
    }

    fun encodeMeasure(): ByteArray = byteArrayOf(COMMAND_PREFIX, 'm'.code.toByte())

    fun decodeSweep(bytes: ByteArray, length: Int, params: SweepParams): List<Sample> {
        val expected = params.responseLen()
        if (length != expected) {
            throw ProtocolException("response has $length bytes, expected $expected")
        }
        return decodeSamples(bytes, 0, length)
    }

    fun decodeSamples(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset): List<Sample> {
        val count = length / BYTES_PER_POINT
        val out = ArrayList<Sample>(count)
        var pos = offset
        for (i in 0 until count) {
            val ch1 = (bytes[pos].toInt() and 0xFF) or ((bytes[pos + 1].toInt() and 0xFF) shl 8)
            val ch2 = (bytes[pos + 2].toInt() and 0xFF) or ((bytes[pos + 3].toInt() and 0xFF) shl 8)
            out.add(Sample(ch1, ch2))
            pos += BYTES_PER_POINT
        }
        return out
    }
}

data class Sample(val ch1: Int, val ch2: Int)

data class SweepParams(
    val startHz: Long,
    val stopHz: Long,
    val points: Int,
) {
    fun stepHz(): Long {
        val denom = (points - 1).coerceAtLeast(1).toLong()
        return ((stopHz - startHz) / denom / Protocol.FREQ_UNIT_HZ) * Protocol.FREQ_UNIT_HZ
    }

    fun freqAt(index: Int): Long = startHz + stepHz() * index.toLong()

    fun segment(first: Int, count: Int): SweepParams {
        val step = stepHz()
        val segStart = startHz + step * first.toLong()
        val segStop = segStart + step * (count - 1).coerceAtLeast(0).toLong()
        return SweepParams(segStart, segStop, count)
    }

    fun responseLen(): Int = points * Protocol.BYTES_PER_POINT

    companion object {
        fun minPoints(startHz: Long, stopHz: Long): Int {
            val span = (stopHz - startHz).coerceAtLeast(0L)
            return ((span / Protocol.STEP_WRAP_HZ) + 2L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        }

        fun create(startHz: Long, stopHz: Long, points: Int): Result<SweepParams> {
            if (startHz < Protocol.MIN_FREQ_HZ || stopHz > Protocol.MAX_FREQ_HZ || startHz >= stopHz) {
                return Result.failure(
                    ProtocolException(
                        "invalid frequency range $startHz Hz to $stopHz Hz " +
                            "(supported: ${Protocol.MIN_FREQ_HZ} Hz to ${Protocol.MAX_FREQ_HZ} Hz, start below stop)"
                    )
                )
            }
            if (points !in 2..9999) {
                return Result.failure(
                    ProtocolException("invalid point count $points (supported: 2 to 9999)")
                )
            }
            val minPts = minPoints(startHz, stopHz)
            if (points < minPts) {
                return Result.failure(
                    ProtocolException(
                        "$points points are too few for this range: the step between points must be " +
                            "below 10 MHz, so at least $minPts points are needed"
                    )
                )
            }
            val alignedStart = (startHz / Protocol.FREQ_UNIT_HZ) * Protocol.FREQ_UNIT_HZ
            return Result.success(SweepParams(alignedStart, stopHz, points))
        }
    }
}
