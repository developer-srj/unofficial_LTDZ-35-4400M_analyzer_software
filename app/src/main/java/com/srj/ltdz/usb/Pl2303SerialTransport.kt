package com.srj.ltdz.usb

import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbInterface
import java.io.IOException

/**
 * Built-in driver for Prolific PL2303 / PL2303G USB-to-serial adapters.
 */
class Pl2303SerialTransport(
    device: UsbDevice,
    connection: UsbDeviceConnection,
    claimed: List<UsbInterface>,
    readEp: android.hardware.usb.UsbEndpoint,
    writeEp: android.hardware.usb.UsbEndpoint,
) : BaseUsbSerialTransport(device, connection, claimed, readEp, writeEp) {

    override fun configure(baudRate: Int, dtr: Boolean, rts: Boolean) {
        val isHxn = device.productId in HXN_PIDS
        if (!isHxn) {
            val buf = ByteArray(1)
            controlIn(VENDOR_IN, 0x01, 0x8484, 0, buf)
            controlOut(VENDOR_OUT, 0x01, 0x0404, 0)
            controlIn(VENDOR_IN, 0x01, 0x8484, 0, buf)
            controlIn(VENDOR_IN, 0x01, 0x8383, 0, buf)
            controlIn(VENDOR_IN, 0x01, 0x8484, 0, buf)
            controlOut(VENDOR_OUT, 0x01, 0x0404, 1)
            controlIn(VENDOR_IN, 0x01, 0x8484, 0, buf)
            controlIn(VENDOR_IN, 0x01, 0x8383, 0, buf)
            controlOut(VENDOR_OUT, 0x01, 0x0000, 1)
            controlOut(VENDOR_OUT, 0x01, 0x0001, 0)
            controlOut(VENDOR_OUT, 0x01, 0x0002, 0x0044)
        } else {
            controlOut(VENDOR_OUT, 0x80, 0x0007, 0x0003)
        }
        val coding = byteArrayOf(
            (baudRate and 0xFF).toByte(),
            ((baudRate ushr 8) and 0xFF).toByte(),
            ((baudRate ushr 16) and 0xFF).toByte(),
            ((baudRate ushr 24) and 0xFF).toByte(),
            0x00,
            0x00,
            0x08,
        )
        controlOut(CLASS_OUT, 0x20, 0, 0, coding)
        val ctrl = (if (dtr) 0x01 else 0x00) or (if (rts) 0x02 else 0x00)
        controlOut(CLASS_OUT, 0x22, ctrl, 0)
    }

    companion object {
        const val VID = 0x067B
        private val HXN_PIDS = setOf(0x23A3, 0x23B3, 0x23C3, 0x23D3, 0x23E3, 0x23F3)
        val PIDS = HXN_PIDS + setOf(0x2303)

        private const val VENDOR_OUT = 0x40
        private const val VENDOR_IN = 0xC0
        private const val CLASS_OUT = 0x21

        fun supports(device: UsbDevice): Boolean =
            device.vendorId == VID && device.productId in PIDS

        fun open(device: UsbDevice, connection: UsbDeviceConnection): Pl2303SerialTransport {
            for (i in 0 until device.interfaceCount) {
                val iface = device.getInterface(i)
                val eps = findBulkEndpoints(iface) ?: continue
                if (connection.claimInterface(iface, true)) {
                    return Pl2303SerialTransport(device, connection, listOf(iface), eps.first, eps.second)
                }
            }
            throw IOException("could not claim PL2303 USB interface")
        }
    }
}
