package com.srj.ltdz.usb

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import com.srj.ltdz.core.ByteTransport
import com.srj.ltdz.core.Protocol
import java.io.IOException

/**
 * Discovers USB serial devices, requests Android USB permission, and opens the
 * matching built-in driver (CH340/CH341, CP210x, FTDI, PL2303, or CDC/ACM).
 */
class UsbSerialManager(
    private val context: Context,
    private val onDevicesChanged: () -> Unit,
    private val onPermissionResult: (device: UsbDevice, granted: Boolean) -> Unit,
) {
    private val usbManager: UsbManager? =
        context.getSystemService(Context.USB_SERVICE) as? UsbManager

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            when (intent.action) {
                ACTION_USB_PERMISSION -> {
                    val device = extractDevice(intent)
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    if (device != null) {
                        onPermissionResult(device, granted)
                    }
                }
                UsbManager.ACTION_USB_DEVICE_ATTACHED,
                UsbManager.ACTION_USB_DEVICE_DETACHED -> onDevicesChanged()
            }
        }
    }

    fun register() {
        val filter = IntentFilter().apply {
            addAction(ACTION_USB_PERMISSION)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            context.registerReceiver(receiver, filter)
        }
    }

    fun unregister() {
        try {
            context.unregisterReceiver(receiver)
        } catch (_: Exception) {
        }
    }

    fun listPorts(): List<UsbPortInfo> {
        val manager = usbManager ?: return emptyList()
        return manager.deviceList.values
            .mapNotNull { device ->
                val driverName = identifyDriver(device) ?: return@mapNotNull null
                UsbPortInfo(
                    id = UsbPortInfo.deviceId(device),
                    device = device,
                    driverName = driverName,
                    vid = device.vendorId,
                    pid = device.productId,
                    product = try {
                        device.productName
                    } catch (_: Exception) {
                        null
                    },
                )
            }
            .sortedBy { it.device.deviceName }
    }

    /** Returns the single CH340 candidate if there is exactly one, mirroring src/ports.rs. */
    fun suggest(ports: List<UsbPortInfo>): UsbPortInfo? {
        val candidates = ports.filter { it.isBoardCandidate }
        return if (candidates.size == 1) candidates[0] else null
    }

    fun hasPermission(device: UsbDevice): Boolean =
        usbManager?.hasPermission(device) == true

    fun requestPermission(device: UsbDevice) {
        val manager = usbManager ?: return
        val intent = Intent(ACTION_USB_PERMISSION).setPackage(context.packageName)
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val pi = PendingIntent.getBroadcast(context, device.deviceId, intent, flags)
        manager.requestPermission(device, pi)
    }

    fun openPort(portId: String): ByteTransport {
        val manager = usbManager ?: throw IOException("USB host unavailable on this device")
        val port = listPorts().firstOrNull { it.id == portId }
            ?: throw IOException("USB device not connected")
        val device = port.device
        if (!manager.hasPermission(device)) {
            requestPermission(device)
            throw IOException("waiting for USB permission")
        }
        val connection = manager.openDevice(device)
            ?: throw IOException("could not open USB device")
        val transport = try {
            when {
                Ch34xSerialTransport.supports(device) -> Ch34xSerialTransport.open(device, connection)
                Cp210xSerialTransport.supports(device) -> Cp210xSerialTransport.open(device, connection)
                FtdiSerialTransport.supports(device) -> FtdiSerialTransport.open(device, connection)
                Pl2303SerialTransport.supports(device) -> Pl2303SerialTransport.open(device, connection)
                CdcAcmSerialTransport.supports(device) -> CdcAcmSerialTransport.open(device, connection)
                else -> throw IOException("unsupported USB serial device")
            }
        } catch (e: Exception) {
            connection.close()
            throw e
        }
        try {
            transport.configure(Protocol.BAUD_RATE, dtr = true, rts = true)
            // Wait for the STM32/CH340 to settle after asserting DTR/RTS (same as src/board.rs).
            Thread.sleep(300)
            transport.discardInput()
        } catch (e: Exception) {
            transport.close()
            throw e
        }
        return transport
    }

    companion object {
        const val ACTION_USB_PERMISSION = "com.srj.ltdz.USB_PERMISSION"

        fun identifyDriver(device: UsbDevice): String? = when {
            Ch34xSerialTransport.supports(device) -> "USB-SERIAL CH340"
            Cp210xSerialTransport.supports(device) -> "CP210x UART"
            FtdiSerialTransport.supports(device) -> "FTDI USB Serial"
            Pl2303SerialTransport.supports(device) -> "PL2303 Serial"
            CdcAcmSerialTransport.supports(device) -> "CDC-ACM Serial"
            else -> null
        }

        private fun extractDevice(intent: Intent): UsbDevice? =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
            }
    }
}
