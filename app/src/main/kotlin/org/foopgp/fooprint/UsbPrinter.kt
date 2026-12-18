package org.foopgp.fooprint

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import java.io.IOException

/**
 * The printer on the USB port: a device of the printer class, written to on
 * its bulk OUT endpoint, as /dev/usb/lp does on a computer.
 */
class UsbPrinter(private val usb: UsbManager, val device: UsbDevice) {

    val name: String get() = listOfNotNull(device.manufacturerName, device.productName)
        .joinToString(" ").ifBlank { device.deviceName }

    /** Writes [data] whole, or throws. */
    fun send(data: ByteArray) {
        val (iface, out) = printerPort(device) ?: throw IOException("no printer port")
        val link = usb.openDevice(device) ?: throw IOException("cannot open the printer")
        try {
            if (!link.claimInterface(iface, true)) throw IOException("printer busy")
            var at = 0
            while (at < data.size) {
                val n = minOf(CHUNK, data.size - at)
                // A copy: the overload taking an offset is Android 9's.
                val piece = data.copyOfRange(at, at + n)
                val sent = link.bulkTransfer(out, piece, n, TIMEOUT_MS)
                if (sent <= 0) throw IOException("the printer stopped answering")
                at += sent
            }
            link.releaseInterface(iface)
        } finally {
            link.close()
        }
    }

    companion object {
        private const val CHUNK = 16384
        private const val TIMEOUT_MS = 10_000
        private const val ASK = "org.foopgp.fooprint.USB_PERMISSION"

        fun printerPort(device: UsbDevice): Pair<UsbInterface, UsbEndpoint>? {
            for (i in 0 until device.interfaceCount) {
                val iface = device.getInterface(i)
                if (iface.interfaceClass != UsbConstants.USB_CLASS_PRINTER) continue
                for (e in 0 until iface.endpointCount) {
                    val ep = iface.getEndpoint(e)
                    if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK && ep.direction == UsbConstants.USB_DIR_OUT) {
                        return iface to ep
                    }
                }
            }
            return null
        }

        /** The printers plugged in, permitted or not. */
        fun plugged(context: Context): List<UsbDevice> {
            val usb = context.getSystemService(Context.USB_SERVICE) as UsbManager
            return usb.deviceList.values.filter { printerPort(it) != null }
        }

        /**
         * The printer, once the system lets us talk to it: asked for when it
         * is not yet allowed, [then] called on the main thread with the answer.
         */
        fun open(context: Context, device: UsbDevice, then: (UsbPrinter?) -> Unit) {
            val app = context.applicationContext
            val usb = app.getSystemService(Context.USB_SERVICE) as UsbManager
            if (usb.hasPermission(device)) return then(UsbPrinter(usb, device))
            val answer = object : BroadcastReceiver() {
                override fun onReceive(c: Context, intent: Intent) {
                    runCatching { app.unregisterReceiver(this) }
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    then(if (granted) UsbPrinter(usb, device) else null)
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                app.registerReceiver(answer, IntentFilter(ASK), Context.RECEIVER_NOT_EXPORTED)
            } else {
                app.registerReceiver(answer, IntentFilter(ASK))
            }
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            usb.requestPermission(device, PendingIntent.getBroadcast(app, 0, Intent(ASK).setPackage(app.packageName), flags))
        }
    }
}
