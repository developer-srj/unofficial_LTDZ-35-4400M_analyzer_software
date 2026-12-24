package com.srj.ltdz.usb

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import com.srj.ltdz.core.ByteTransport
import java.io.IOException
import java.util.ArrayDeque

data class UsbPortInfo(
    val id: String,
    val device: UsbDevice,
    val driverName: String,
    val vid: Int,
    val pid: Int,
    val product: String?,
) {
    /** True when the USB identity matches the CH340 converter used on the LTDZ 35-4400M board. */
    val isBoardCandidate: Boolean
        get() = vid == CH340_VID && pid == CH340_PID

    fun displayName(): String {
        val label = product?.takeIf { it.isNotBlank() } ?: driverName
        val mark = if (isBoardCandidate) " *" else ""
        return "${device.deviceName} $label$mark"
    }

    companion object {
        const val CH340_VID = 0x1A86
        const val CH340_PID = 0x7523

        fun deviceId(device: UsbDevice): String = "usb:${device.deviceId}:${device.vendorId}:${device.productId}"
    }
}

/** Base class for built-in Android USB Host serial drivers. */
abstract class BaseUsbSerialTransport(
    protected val device: UsbDevice,
    protected val connection: UsbDeviceConnection,
    private val claimedInterfaces: List<UsbInterface>,
    protected val readEndpoint: UsbEndpoint,
    protected val writeEndpoint: UsbEndpoint,
) : ByteTransport {
    private val readBuffer = ByteArray(maxOf(readEndpoint.maxPacketSize * 4, 256))
    private val leftover = ArrayDeque<Byte>()
    @Volatile
    private var isClosed = false

    abstract fun configure(baudRate: Int, dtr: Boolean = true, rts: Boolean = true)

    /** Optional hook to strip driver-specific packet framing (e.g. FTDI 2-byte status header). */
    protected open fun decodeReadPacket(raw: ByteArray, length: Int, out: ArrayDeque<Byte>) {
        for (i in 0 until length) {
            out.addLast(raw[i])
        }
    }

    override fun read(buf: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int {
        if (isClosed) throw IOException("USB device closed")
        if (length <= 0) return 0

        if (leftover.isNotEmpty()) {
            val n = minOf(length, leftover.size)
            for (i in 0 until n) {
                buf[offset + i] = leftover.pollFirst() ?: 0
            }
            return n
        }

        val received = connection.bulkTransfer(readEndpoint, readBuffer, readBuffer.size, timeoutMs)
        if (received < 0) {
            return 0
        }
        if (received == 0) return 0

        decodeReadPacket(readBuffer, received, leftover)
        val n = minOf(length, leftover.size)
        for (i in 0 until n) {
            buf[offset + i] = leftover.pollFirst() ?: 0
        }
        return n
    }

    override fun write(data: ByteArray, timeoutMs: Int) {
        if (isClosed) throw IOException("USB device closed")
        var pos = 0
        while (pos < data.size) {
            val chunk = minOf(data.size - pos, maxOf(writeEndpoint.maxPacketSize, 64))
            val slice = if (pos == 0 && chunk == data.size) data else data.copyOfRange(pos, pos + chunk)
            val sent = connection.bulkTransfer(writeEndpoint, slice, slice.size, timeoutMs)
            if (sent < 0) {
                throw IOException("USB bulk write failed ($sent)")
            }
            if (sent == 0) {
                throw IOException("USB bulk write timed out")
            }
            pos += sent
        }
    }

    override fun discardInput() {
        leftover.clear()
        val scratch = ByteArray(maxOf(readEndpoint.maxPacketSize, 64))
        repeat(8) {
            val n = connection.bulkTransfer(readEndpoint, scratch, scratch.size, 25)
            if (n <= 0) return
        }
    }

    override fun close() {
        if (isClosed) return
        isClosed = true
        for (iface in claimedInterfaces) {
            try {
                connection.releaseInterface(iface)
            } catch (_: Exception) {
            }
        }
        try {
            connection.close()
        } catch (_: Exception) {
        }
    }

    protected fun controlOut(requestType: Int, request: Int, value: Int, index: Int, data: ByteArray? = null, timeoutMs: Int = 500): Int {
        val len = data?.size ?: 0
        return connection.controlTransfer(requestType, request, value, index, data, len, timeoutMs)
    }

    protected fun controlIn(requestType: Int, request: Int, value: Int, index: Int, buf: ByteArray, timeoutMs: Int = 500): Int {
        return connection.controlTransfer(requestType, request, value, index, buf, buf.size, timeoutMs)
    }

    companion object {
        fun findBulkEndpoints(iface: UsbInterface): Pair<UsbEndpoint, UsbEndpoint>? {
            var readEp: UsbEndpoint? = null
            var writeEp: UsbEndpoint? = null
            for (i in 0 until iface.endpointCount) {
                val ep = iface.getEndpoint(i)
                if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                    if (ep.direction == UsbConstants.USB_DIR_IN && readEp == null) {
                        readEp = ep
                    } else if (ep.direction == UsbConstants.USB_DIR_OUT && writeEp == null) {
                        writeEp = ep
                    }
                }
            }
            return if (readEp != null && writeEp != null) readEp to writeEp else null
        }
    }
}
