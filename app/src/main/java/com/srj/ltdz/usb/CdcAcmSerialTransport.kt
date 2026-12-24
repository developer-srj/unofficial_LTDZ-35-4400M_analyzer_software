package com.srj.ltdz.usb

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbInterface
import java.io.IOException

/**
 * Built-in driver for USB CDC/ACM serial devices:
 * STM32 Virtual COM Port (0x0483:0x5740), WCH CH343/CH9102/CH344/CH9143, and generic CDC-ACM.
 */
class CdcAcmSerialTransport(
    device: UsbDevice,
    connection: UsbDeviceConnection,
    claimed: List<UsbInterface>,
    private val controlInterfaceIndex: Int,
    readEp: android.hardware.usb.UsbEndpoint,
    writeEp: android.hardware.usb.UsbEndpoint,
) : BaseUsbSerialTransport(device, connection, claimed, readEp, writeEp) {

    override fun configure(baudRate: Int, dtr: Boolean, rts: Boolean) {
        // SET_LINE_CODING: 32-bit LE baud, 1 stop bit (0), no parity (0), 8 data bits (8).
        val coding = byteArrayOf(
            (baudRate and 0xFF).toByte(),
            ((baudRate ushr 8) and 0xFF).toByte(),
            ((baudRate ushr 16) and 0xFF).toByte(),
            ((baudRate ushr 24) and 0xFF).toByte(),
            0x00,
            0x00,
            0x08,
        )
        controlOut(REQTYPE_HOST_TO_INTERFACE, SET_LINE_CODING, 0, controlInterfaceIndex, coding)
        val ctrl = (if (dtr) 0x01 else 0x00) or (if (rts) 0x02 else 0x00)
        controlOut(REQTYPE_HOST_TO_INTERFACE, SET_CONTROL_LINE_STATE, ctrl, controlInterfaceIndex)
    }

    companion object {
        private const val REQTYPE_HOST_TO_INTERFACE = 0x21
        private const val SET_LINE_CODING = 0x20
        private const val SET_CONTROL_LINE_STATE = 0x22

        private val WCH_CDC_PIDS = setOf(0x55D3, 0x55D4, 0x55D5, 0x55D8)
        private const val STM_VID = 0x0483
        private const val STM_VCP_PID = 0x5740

        fun supports(device: UsbDevice): Boolean {
            if (device.vendorId == Ch34xSerialTransport.VID && device.productId in WCH_CDC_PIDS) return true
            if (device.vendorId == STM_VID && device.productId == STM_VCP_PID) return true
            if (device.deviceClass == UsbConstants.USB_CLASS_COMM) return true
            for (i in 0 until device.interfaceCount) {
                if (device.getInterface(i).interfaceClass == UsbConstants.USB_CLASS_COMM) return true
            }
            return false
        }

        fun open(device: UsbDevice, connection: UsbDeviceConnection): CdcAcmSerialTransport {
            var ctrlIface: UsbInterface? = null
            var dataIface: UsbInterface? = null
            var eps: Pair<android.hardware.usb.UsbEndpoint, android.hardware.usb.UsbEndpoint>? = null

            for (i in 0 until device.interfaceCount) {
                val iface = device.getInterface(i)
                if (iface.interfaceClass == UsbConstants.USB_CLASS_COMM && ctrlIface == null) {
                    ctrlIface = iface
                }
                if (iface.interfaceClass == UsbConstants.USB_CLASS_CDC_DATA && dataIface == null) {
                    val found = findBulkEndpoints(iface)
                    if (found != null) {
                        dataIface = iface
                        eps = found
                    }
                }
            }
            // Fallback: pick any interface with bulk IN/OUT endpoints.
            if (dataIface == null || eps == null) {
                for (i in 0 until device.interfaceCount) {
                    val iface = device.getInterface(i)
                    val found = findBulkEndpoints(iface)
                    if (found != null) {
                        dataIface = iface
                        eps = found
                        break
                    }
                }
            }
            if (dataIface == null || eps == null) {
                throw IOException("no CDC/ACM data endpoints found")
            }

            val claimed = ArrayList<UsbInterface>()
            if (ctrlIface != null && ctrlIface != dataIface && connection.claimInterface(ctrlIface, true)) {
                claimed.add(ctrlIface)
            }
            if (!connection.claimInterface(dataIface, true)) {
                claimed.forEach { connection.releaseInterface(it) }
                throw IOException("could not claim CDC/ACM data interface")
            }
            claimed.add(dataIface)
            val ctrlIndex = ctrlIface?.id ?: dataIface.id
            return CdcAcmSerialTransport(device, connection, claimed, ctrlIndex, eps.first, eps.second)
        }
    }
}
