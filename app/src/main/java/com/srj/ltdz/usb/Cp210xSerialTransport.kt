package com.srj.ltdz.usb

import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbInterface
import java.io.IOException

/**
 * Built-in driver for Silicon Labs CP210x USB-to-UART bridges (CP2102, CP2104, CP2105, CP2108).
 */
class Cp210xSerialTransport(
    device: UsbDevice,
    connection: UsbDeviceConnection,
    claimed: List<UsbInterface>,
    private val interfaceIndex: Int,
    readEp: android.hardware.usb.UsbEndpoint,
    writeEp: android.hardware.usb.UsbEndpoint,
) : BaseUsbSerialTransport(device, connection, claimed, readEp, writeEp) {

    override fun configure(baudRate: Int, dtr: Boolean, rts: Boolean) {
        // Enable UART.
        controlOut(REQTYPE_HOST_TO_INTERFACE, CMD_IFC_ENABLE, 0x0001, interfaceIndex)
        // Set baud rate (32-bit LE).
        val baudBytes = byteArrayOf(
            (baudRate and 0xFF).toByte(),
            ((baudRate ushr 8) and 0xFF).toByte(),
            ((baudRate ushr 16) and 0xFF).toByte(),
            ((baudRate ushr 24) and 0xFF).toByte(),
        )
        controlOut(REQTYPE_HOST_TO_INTERFACE, CMD_SET_BAUDRATE, 0, interfaceIndex, baudBytes)
        // 8 data bits, no parity, 1 stop bit.
        controlOut(REQTYPE_HOST_TO_INTERFACE, CMD_SET_LINE_CTL, 0x0800, interfaceIndex)
        // Assert DTR & RTS.
        val ctrl = (if (dtr) 0x0101 else 0x0100) or (if (rts) 0x0202 else 0x0200)
        controlOut(REQTYPE_HOST_TO_INTERFACE, CMD_SET_MHS, ctrl, interfaceIndex)
    }

    override fun close() {
        try {
            controlOut(REQTYPE_HOST_TO_INTERFACE, CMD_IFC_ENABLE, 0x0000, interfaceIndex)
        } catch (_: Exception) {
        }
        super.close()
    }

    companion object {
        const val VID = 0x10C4
        val PIDS = setOf(0xEA60, 0xEA70, 0xEA71, 0xEA80)

        private const val REQTYPE_HOST_TO_INTERFACE = 0x41
        private const val CMD_IFC_ENABLE = 0x00
        private const val CMD_SET_LINE_CTL = 0x03
        private const val CMD_SET_MHS = 0x07
        private const val CMD_SET_BAUDRATE = 0x1E

        fun supports(device: UsbDevice): Boolean =
            device.vendorId == VID && device.productId in PIDS

        fun open(device: UsbDevice, connection: UsbDeviceConnection): Cp210xSerialTransport {
            for (i in 0 until device.interfaceCount) {
                val iface = device.getInterface(i)
                val eps = findBulkEndpoints(iface) ?: continue
                if (connection.claimInterface(iface, true)) {
                    return Cp210xSerialTransport(device, connection, listOf(iface), iface.id, eps.first, eps.second)
                }
            }
            throw IOException("could not claim CP210x USB interface")
        }
    }
}
