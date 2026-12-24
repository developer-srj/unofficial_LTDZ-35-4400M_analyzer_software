package com.srj.ltdz.usb

import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbInterface
import java.io.IOException
import java.util.ArrayDeque

/**
 * Built-in driver for FTDI USB-to-serial adapters (FT232R, FT2232, FT4232, FT232H, FT230X/FT231X).
 */
class FtdiSerialTransport(
    device: UsbDevice,
    connection: UsbDeviceConnection,
    claimed: List<UsbInterface>,
    private val portIndex: Int,
    readEp: android.hardware.usb.UsbEndpoint,
    writeEp: android.hardware.usb.UsbEndpoint,
) : BaseUsbSerialTransport(device, connection, claimed, readEp, writeEp) {

    override fun configure(baudRate: Int, dtr: Boolean, rts: Boolean) {
        // Reset device.
        controlOut(REQTYPE_HOST_TO_DEVICE, CMD_RESET, 0, portIndex)
        // Purge RX & TX buffers.
        controlOut(REQTYPE_HOST_TO_DEVICE, CMD_RESET, 1, portIndex)
        controlOut(REQTYPE_HOST_TO_DEVICE, CMD_RESET, 2, portIndex)
        // 8 data bits, no parity, 1 stop bit.
        controlOut(REQTYPE_HOST_TO_DEVICE, CMD_SET_DATA, 0x0008, portIndex)
        // Baud rate (3 MHz base clock).
        val (value, index) = computeBaudDivisor(baudRate)
        val fullIndex = (index shl 8) or portIndex
        controlOut(REQTYPE_HOST_TO_DEVICE, CMD_SET_BAUD, value, fullIndex)
        // DTR & RTS.
        val ctrl = (if (dtr) 0x0101 else 0x0100) or (if (rts) 0x0202 else 0x0200)
        controlOut(REQTYPE_HOST_TO_DEVICE, CMD_MODEM_CTRL, ctrl, portIndex)
    }

    override fun decodeReadPacket(raw: ByteArray, length: Int, out: ArrayDeque<Byte>) {
        // Every FTDI USB packet begins with 2 modem status bytes.
        val packetSize = maxOf(readEndpoint.maxPacketSize, 64)
        var offset = 0
        while (offset < length) {
            val end = minOf(offset + packetSize, length)
            for (i in (offset + 2) until end) {
                out.addLast(raw[i])
            }
            offset = end
        }
    }

    companion object {
        const val VID = 0x0403
        val PIDS = setOf(0x6001, 0x6010, 0x6011, 0x6014, 0x6015)

        private const val REQTYPE_HOST_TO_DEVICE = 0x40
        private const val CMD_RESET = 0x00
        private const val CMD_MODEM_CTRL = 0x01
        private const val CMD_SET_BAUD = 0x03
        private const val CMD_SET_DATA = 0x04

        private val FRAC_CODE = intArrayOf(0, 3, 2, 4, 1, 5, 6, 7)

        fun supports(device: UsbDevice): Boolean =
            device.vendorId == VID && device.productId in PIDS

        fun computeBaudDivisor(baudRate: Int): Pair<Int, Int> {
            val divisor8 = (3_000_000L * 8L / baudRate.toLong()).toInt()
            val intPart = divisor8 shr 3
            val fracIndex = divisor8 and 0x07
            val encoded = intPart or (FRAC_CODE[fracIndex] shl 14)
            return (encoded and 0xFFFF) to ((encoded ushr 16) and 0xFFFF)
        }

        fun open(device: UsbDevice, connection: UsbDeviceConnection): FtdiSerialTransport {
            for (i in 0 until device.interfaceCount) {
                val iface = device.getInterface(i)
                val eps = findBulkEndpoints(iface) ?: continue
                if (connection.claimInterface(iface, true)) {
                    return FtdiSerialTransport(device, connection, listOf(iface), i + 1, eps.first, eps.second)
                }
            }
            throw IOException("could not claim FTDI USB interface")
        }
    }
}
