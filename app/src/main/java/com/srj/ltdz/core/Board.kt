package com.srj.ltdz.core

import java.io.Closeable
import java.io.IOException

class BoardException(message: String, cause: Throwable? = null) : Exception(message, cause)

data class Sweep(val params: SweepParams, val samples: List<Sample>)

/**
 * Talking to an LTDZ 35-4400M board over any ByteTransport (USB serial driver or simulator).
 */
class Board(private val transport: ByteTransport) : Closeable {
    private var tuned = false

    fun sweep(params: SweepParams): Sweep = sweepWithProgress(params) { _, _ -> }

    fun sweepWithProgress(
        params: SweepParams,
        onPoints: (firstIndex: Int, points: List<Sample>) -> Unit,
    ): Sweep {
        try {
            if (!tuned) {
                // Park the synthesizer at start frequency first to prevent first-point transient.
                setFixedFrequency(params.startHz)
                Thread.sleep(SETTLE_MS)
            }
            transport.write(Protocol.encodeSweep(params, 0))
            transport.flush()

            val expected = params.responseLen()
            val buf = ByteArray(expected)
            var received = 0
            var reported = 0
            val deadline = System.nanoTime() + (expected.toLong() * 2_000_000L).coerceAtLeast(1_500_000_000L)
            while (received < expected) {
                val n = transport.read(buf, received, expected - received, 500)
                if (n <= 0) {
                    if (System.nanoTime() >= deadline || n == 0) break
                } else {
                    received += n
                }
                val complete = received / Protocol.BYTES_PER_POINT
                if (complete > reported) {
                    val from = reported * Protocol.BYTES_PER_POINT
                    val len = (complete - reported) * Protocol.BYTES_PER_POINT
                    onPoints(reported, Protocol.decodeSamples(buf, from, len))
                    reported = complete
                }
            }
            if (received < expected) {
                throw BoardException(
                    "timeout: received $received of $expected bytes (if the board stays mute, unplug and replug the USB cable)"
                )
            }
            return Sweep(params, Protocol.decodeSweep(buf, expected, params))
        } catch (e: BoardException) {
            throw e
        } catch (e: IOException) {
            throw BoardException("serial I/O error: ${e.message}", e)
        } catch (e: ProtocolException) {
            throw BoardException(e.message ?: "protocol error", e)
        }
    }

    fun measure(): Int {
        try {
            transport.write(Protocol.encodeMeasure())
            transport.flush()
            val buf = ByteArray(Protocol.BYTES_PER_POINT)
            var received = 0
            while (received < buf.size) {
                val n = transport.read(buf, received, buf.size - received, 500)
                if (n <= 0) break
                received += n
            }
            if (received < buf.size) {
                throw BoardException(
                    "timeout: received $received of ${buf.size} bytes (if the board stays mute, unplug and replug the USB cable)"
                )
            }
            return Protocol.decodeSamples(buf, 0, buf.size)[0].ch1
        } catch (e: BoardException) {
            throw e
        } catch (e: IOException) {
            throw BoardException("serial I/O error: ${e.message}", e)
        }
    }

    /**
     * Sets the board's frequency (0 Hz stops the output). Sent twice for non-zero
     * frequencies because the board ignores the first `f` after `f000000000`.
     */
    fun setFixedFrequency(freqHz: Long) {
        try {
            val cmd = Protocol.encodeFixedFrequency(freqHz)
            val repeats = if (freqHz == 0L) 1 else 2
            repeat(repeats) {
                transport.write(cmd)
            }
            transport.flush()
            tuned = freqHz != 0L
        } catch (e: IOException) {
            throw BoardException("serial I/O error: ${e.message}", e)
        }
    }

    fun sweepSegmented(
        params: SweepParams,
        segmentPoints: Int,
        onPoints: (firstIndex: Int, points: List<Sample>) -> Unit,
        keepGoing: () -> Boolean,
    ): Sweep? {
        val total = params.points
        val segSize = segmentPoints.coerceAtLeast(2)
        val samples = ArrayList<Sample>(total)
        var first = 0
        while (first < total) {
            var count = segSize.coerceAtMost(total - first)
            if (total - first - count == 1) {
                count += 1
            }
            val part = params.segment(first, count)
            val swept = sweepWithProgress(part) { offset, points ->
                onPoints(first + offset, points)
            }
            samples.addAll(swept.samples)
            first += count
            if (first < total && !keepGoing()) {
                return null
            }
        }
        return Sweep(params, samples)
    }

    override fun close() {
        try {
            transport.close()
        } catch (_: IOException) {
        }
    }

    companion object {
        private const val SETTLE_MS = 50L
    }
}
