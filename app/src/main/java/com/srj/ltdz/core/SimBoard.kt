package com.srj.ltdz.core

import java.io.IOException
import java.util.ArrayDeque
import kotlin.math.exp
import kotlin.math.max

/**
 * Software simulation of the LTDZ 35-4400M board matching src/sim.rs.
 * Synthetic peaks at 433.9 MHz, 940.0 MHz, and 2437.0 MHz, plus the real board's
 * f000000000 ignore-next-f quirk and mandatory 24-char sweep delay field.
 */
class SimBoard : ByteTransport {
    private val incoming = ArrayList<Byte>()
    private val outgoing = ArrayDeque<Byte>()
    private var tunedHz: Long = 0L
    private var ignoreNextF: Boolean = false

    @Synchronized
    override fun write(data: ByteArray, timeoutMs: Int) {
        for (b in data) {
            incoming.add(b)
        }
        handle()
    }

    @Synchronized
    override fun read(buf: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int {
        if (outgoing.isEmpty()) {
            return 0
        }
        val n = length.coerceAtMost(outgoing.size)
        for (i in 0 until n) {
            buf[offset + i] = outgoing.pollFirst() ?: 0
        }
        return n
    }

    @Synchronized
    override fun discardInput() {
        outgoing.clear()
    }

    override fun close() {
        // Nothing to release.
    }

    private fun handle() {
        while (true) {
            val prefixPos = incoming.indexOf(Protocol.COMMAND_PREFIX)
            if (prefixPos < 0) {
                incoming.clear()
                return
            }
            if (prefixPos > 0) {
                incoming.subList(0, prefixPos).clear()
            }
            if (incoming.size < 2) return
            val kind = incoming[1].toInt().toChar()
            when (kind) {
                'x' -> {
                    val total = 2 + Protocol.SWEEP_FIELDS_LEN
                    if (incoming.size < total) return
                    val fieldBytes = ByteArray(Protocol.SWEEP_FIELDS_LEN) { i -> incoming[2 + i] }
                    incoming.subList(0, total).clear()
                    sweep(fieldBytes)
                }
                'f' -> {
                    if (incoming.size < 11) return
                    val digits = String(ByteArray(9) { i -> incoming[2 + i] }, Charsets.US_ASCII)
                    incoming.subList(0, 11).clear()
                    val units = digits.toLongOrNull() ?: 0L
                    if (units == 0L) {
                        tunedHz = 0L
                        ignoreNextF = true
                    } else if (ignoreNextF) {
                        ignoreNextF = false
                    } else {
                        tunedHz = units * Protocol.FREQ_UNIT_HZ
                    }
                }
                'm' -> {
                    incoming.subList(0, 2).clear()
                    emitSample(levelAt(tunedHz))
                }
                'v' -> {
                    incoming.subList(0, 2).clear()
                    outgoing.addLast(0x77.toByte())
                }
                's' -> {
                    incoming.subList(0, 2).clear()
                    outgoing.addLast(0x0A.toByte())
                    outgoing.addLast(0x00.toByte())
                    outgoing.addLast(0x00.toByte())
                    outgoing.addLast(0x00.toByte())
                }
                else -> {
                    incoming.subList(0, 2).clear()
                }
            }
        }
    }

    private fun sweep(fields: ByteArray) {
        val text = String(fields, Charsets.US_ASCII)
        val start = text.substring(0, 9).toLongOrNull() ?: return
        val step = text.substring(9, 17).toLongOrNull() ?: return
        val points = text.substring(17, 21).toIntOrNull() ?: return
        for (i in 0 until points) {
            emitSample(levelAt((start + step * i.toLong()) * Protocol.FREQ_UNIT_HZ))
        }
    }

    private fun emitSample(value: Int) {
        val lo = (value and 0xFF).toByte()
        val hi = ((value ushr 8) and 0xFF).toByte()
        outgoing.addLast(lo)
        outgoing.addLast(hi)
        outgoing.addLast(lo)
        outgoing.addLast(hi)
    }

    companion object {
        fun levelAt(freqHz: Long): Int {
            val f = freqHz.toDouble() / 1e6
            var v = 150.0 + ((freqHz / 7919L) % 5L).toDouble()
            val peaks = arrayOf(
                doubleArrayOf(433.9, 3.0, 20.0),
                doubleArrayOf(940.0, 8.0, 160.0),
                doubleArrayOf(2437.0, 12.0, 120.0),
            )
            for (p in peaks) {
                val d = (f - p[0]) / p[1]
                v = max(v, 150.0 + p[2] * exp(-d * d))
            }
            return v.toInt()
        }
    }
}
