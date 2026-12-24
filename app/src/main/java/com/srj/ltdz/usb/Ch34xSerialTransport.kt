package com.srj.ltdz.usb

import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbInterface
import java.io.IOException

/**
 * Built-in driver for WCH CH340 / CH341 USB-to-serial chips (primary LTDZ 35-4400M chip: 1A86:7523).
 * No external driver app or kernel module required.
 */
class Ch34xSerialTransport(
    device: UsbDevice,
    connection: UsbDeviceConnection,
    claimed: List<UsbInterface>,
    readEp: android.hardware.usb.UsbEndpoint,
    writeEp: android.hardware.usb.UsbEndpoint,
) : BaseUsbSerialTransport(device, connection, claimed, readEp, writeEp) {

    override fun configure(baudRate: Int, dtr: Boolean, rts: Boolean) {
        val buf = ByteArray(2)
        // Read chip version (non-fatal if device ignores it).
        controlIn(REQTYPE_DEVICE_TO_HOST, CMD_CHECK_VERSION, 0, 0, buf)

        // Initialize CH34x UART subsystem.
        if (controlOut(REQTYPE_HOST_TO_DEVICE, CMD_SERIAL_INIT, 0, 0) < 0) {
            throw IOException("CH34x init failed")
        }
        setBaudRate(baudRate)
        // 8 data bits, no parity, 1 stop bit, enable TX/RX.
        if (controlOut(REQTYPE_HOST_TO_DEVICE, CMD_WRITE_REG, REG_LCR, 0x00C3) < 0) {
            throw IOException("CH34x line control failed")
        }
        setModemControl(dtr, rts)
    }

    private fun setBaudRate(baudRate: Int) {
        val (divisorIndex, fracValue) = computeBaudRegisters(baudRate)
        if (controlOut(REQTYPE_HOST_TO_DEVICE, CMD_WRITE_REG, REG_BAUD_DIV, divisorIndex) < 0) {
            throw IOException("CH34x baud divisor failed")
        }
        if (controlOut(REQTYPE_HOST_TO_DEVICE, CMD_WRITE_REG, REG_BAUD_LOW, fracValue) < 0) {
            throw IOException("CH34x baud factor failed")
        }
    }

    private fun setModemControl(dtr: Boolean, rts: Boolean) {
        // DTR and RTS are active-low on CH34x.
        var bits = 0
        if (dtr) bits = bits or BIT_DTR
        if (rts) bits = bits or BIT_RTS
        val value = bits.inv() and 0xFF
        controlOut(REQTYPE_HOST_TO_DEVICE, CMD_MODEM_CTRL, value, 0)
    }

    companion object {
        const val VID = 0x1A86
        val PIDS = setOf(0x7523, 0x5523, 0x7522, 0x5512)

        private const val REQTYPE_HOST_TO_DEVICE = 0x40
        private const val REQTYPE_DEVICE_TO_HOST = 0xC0

        private const val CMD_CHECK_VERSION = 0x5F
        private const val CMD_WRITE_REG = 0x9A
        private const val CMD_SERIAL_INIT = 0xA1
        private const val CMD_MODEM_CTRL = 0xA4

        private const val REG_BAUD_DIV = 0x1312
        private const val REG_BAUD_LOW = 0x0F2C
        private const val REG_LCR = 0x2518

        private const val BIT_DTR = 0x20
        private const val BIT_RTS = 0x40

        private const val BAUD_BASE_FACTOR = 1532620800L
        private const val BAUD_BASE_DIV_MAX = 3

        fun supports(device: UsbDevice): Boolean =
            device.vendorId == VID && device.productId in PIDS

        /**
         * Computes CH340/CH341 divisor (reg 0x1312) and low factor (reg 0x0F2C).
         * Matches Linux kernel drivers/usb/serial/ch341.c.
         */
        fun computeBaudRegisters(baudRate: Int): Pair<Int, Int> {
            require(baudRate > 0) { "baudRate must be positive" }
            var factor = BAUD_BASE_FACTOR / baudRate.toLong()
            var divisor = BAUD_BASE_DIV_MAX
            while (factor > 0xFFF0L && divisor > 0) {
                factor = factor shr 3
                divisor--
            }
            if (factor > 0xFFF0L) {
                throw IllegalArgumentException("unsupported baud rate $baudRate")
            }
            factor = 0x10000L - factor
            val a = ((factor.toInt() and 0xFF00) or divisor or 0x80)
            val b = factor.toInt() and 0xFF
            return a to b
        }

        fun open(device: UsbDevice, connection: UsbDeviceConnection): Ch34xSerialTransport {
            for (i in 0 until device.interfaceCount) {
                val iface = device.getInterface(i)
                val eps = findBulkEndpoints(iface) ?: continue
                if (connection.claimInterface(iface, true)) {
                    return Ch34xSerialTransport(device, connection, listOf(iface), eps.first, eps.second)
                }
            }
            throw IOException("could not claim CH34x USB interface")
        }
    }
}
