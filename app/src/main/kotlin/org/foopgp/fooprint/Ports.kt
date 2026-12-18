package org.foopgp.fooprint

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import java.io.Closeable
import java.io.IOException
import java.util.UUID

/** Where a printer is: plugged in by USB, or paired over Bluetooth. */
sealed class Port {
    /** Stable while the printer stays where it is: the print framework keys printers on it. */
    abstract val id: String
    abstract val name: String

    class Usb(val device: UsbDevice) : Port() {
        override val id get() = "usb:" + device.deviceName
        /** "PeriPage Printer" + "Printer" said once, and the way it is plugged: Bluetooth names its own. */
        override val name get() = listOfNotNull(device.manufacturerName, device.productName)
            .flatMap { usbWords(it) }.distinct()
            .joinToString(" ").ifBlank { device.deviceName } + " USB"
    }

    class Bluetooth(val device: BluetoothDevice, override val name: String) : Port() {
        override val id get() = "bt:" + device.address
    }
}

/**
 * The words of a USB string descriptor: printers pad theirs with NULs or
 * odd spaces, which would keep "Printer" and "Printer" apart.
 */
internal fun usbWords(s: String): List<String> =
    s.filterNot { it.isISOControl() }.split(Regex("[\\s\\u00A0]+")).filter { it.isNotEmpty() }

/** Something to write a print to, a page after another. */
interface Link : Closeable {
    /** Whether the bytes must go a row at a time, spaced: see [Xpp.pieces]. */
    val paced: Boolean
    fun write(data: ByteArray)
}

object Ports {

    private const val ASK = "org.foopgp.fooprint.USB_PERMISSION"

    /** The serial port profile, which the PeriPage printers answer on. */
    private val SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

    /** Between two rows over Bluetooth, as peripage-python waits. */
    const val ROW_PAUSE_MS = 10L

    /** Every printer that can be printed to now. */
    fun all(context: Context): List<Port> = usb(context) + bluetooth(context)

    fun usb(context: Context): List<Port.Usb> {
        val usb = context.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return emptyList()
        return usb.deviceList.values.filter { printerPort(it) != null }.map { Port.Usb(it) }
    }

    /** Whether Bluetooth printers can be listed: Android 12 asks the person first. */
    fun bluetoothAllowed(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    /**
     * The printers paired in the system's Bluetooth settings: a device that
     * says it is a printer, or whose name says PeriPage or A40. Pairing is
     * the system's: this neither scans nor pairs.
     */
    @SuppressLint("MissingPermission")
    fun bluetooth(context: Context): List<Port.Bluetooth> {
        if (!bluetoothAllowed(context)) return emptyList()
        val adapter = adapter(context) ?: return emptyList()
        if (!adapter.isEnabled) return emptyList()
        return runCatching { adapter.bondedDevices.orEmpty() }.getOrDefault(emptySet())
            .filter { d ->
                val name = d.name.orEmpty()
                val printer = d.bluetoothClass?.let {
                    it.majorDeviceClass == BluetoothClass.Device.Major.IMAGING
                } ?: false
                printer || Regex("peri|a40|munbyn", RegexOption.IGNORE_CASE).containsMatchIn(name)
            }
            .map { Port.Bluetooth(it, it.name ?: it.address) }
    }

    private fun adapter(context: Context): BluetoothAdapter? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    /**
     * Whether the system lets us use [port], asked for when it is a USB
     * printer not yet allowed; [then] is called with the answer.
     */
    fun permit(context: Context, port: Port, then: (Boolean) -> Unit) {
        when (port) {
            is Port.Bluetooth -> then(bluetoothAllowed(context))
            is Port.Usb -> {
                val app = context.applicationContext
                val usb = app.getSystemService(Context.USB_SERVICE) as UsbManager
                if (usb.hasPermission(port.device)) return then(true)
                val answer = object : BroadcastReceiver() {
                    override fun onReceive(c: Context, intent: Intent) {
                        runCatching { app.unregisterReceiver(this) }
                        then(intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false))
                    }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    app.registerReceiver(answer, IntentFilter(ASK), Context.RECEIVER_NOT_EXPORTED)
                } else {
                    app.registerReceiver(answer, IntentFilter(ASK))
                }
                val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
                usb.requestPermission(port.device, PendingIntent.getBroadcast(app, 0, Intent(ASK).setPackage(app.packageName), flags))
            }
        }
    }

    /** Opens [port], once permitted. Blocks: not on the main thread. */
    fun connect(context: Context, port: Port): Link = when (port) {
        is Port.Usb -> UsbLink(context.getSystemService(Context.USB_SERVICE) as UsbManager, port.device)
        is Port.Bluetooth -> BluetoothLink(context, port.device)
    }

    /** Sends a page the way [link] wants it. */
    fun print(link: Link, raster: Xpp.Raster, density: Int) {
        val start = System.currentTimeMillis()
        if (!link.paced) {
            link.write(Xpp.page(raster, density))
        } else {
            for (piece in Xpp.pieces(raster, density)) {
                link.write(piece)
                Thread.sleep(ROW_PAUSE_MS)
            }
        }
        android.util.Log.i("fooprint", "page of ${raster.rows} rows sent in ${System.currentTimeMillis() - start} ms")
    }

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

    /** The bulk OUT endpoint of the printer interface, as /dev/usb/lp writes to it. */
    private class UsbLink(usb: UsbManager, device: UsbDevice) : Link {
        override val paced = false
        private val iface: UsbInterface
        private val out: UsbEndpoint
        private val connection: UsbDeviceConnection

        init {
            val (i, o) = printerPort(device) ?: throw IOException("no printer port")
            iface = i
            out = o
            connection = usb.openDevice(device) ?: throw IOException("cannot open the printer")
            if (!connection.claimInterface(iface, true)) {
                connection.close()
                throw IOException("printer busy")
            }
        }

        override fun write(data: ByteArray) {
            var at = 0
            while (at < data.size) {
                val n = minOf(16384, data.size - at)
                // A copy: the overload taking an offset is Android 9's.
                val sent = connection.bulkTransfer(out, data.copyOfRange(at, at + n), n, 10_000)
                if (sent <= 0) throw IOException("the printer stopped answering")
                at += sent
            }
        }

        override fun close() {
            runCatching { connection.releaseInterface(iface) }
            connection.close()
        }
    }

    /** A serial link over Bluetooth classic (RFCOMM), channel 1 if the profile is not announced. */
    @SuppressLint("MissingPermission")
    private class BluetoothLink(context: Context, device: BluetoothDevice) : Link {
        override val paced = true
        private val socket: BluetoothSocket

        init {
            // Discovery slows a connection down, and fails it at times.
            runCatching { adapter(context)?.cancelDiscovery() }
            socket = try {
                device.createRfcommSocketToServiceRecord(SPP).also { it.connect() }
                    .also { android.util.Log.i("fooprint", "connected to ${device.address} by the serial port profile") }
            } catch (first: IOException) {
                android.util.Log.i("fooprint", "serial port profile refused (${first.message}), trying channel 1")
                // What peripage-python does: channel 1, without asking which.
                try {
                    (device.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
                        .invoke(device, 1) as BluetoothSocket).also { it.connect() }
                } catch (e: Exception) {
                    throw IOException("cannot reach the printer over Bluetooth", first)
                }
            }
        }

        override fun write(data: ByteArray) {
            socket.outputStream.write(data)
            socket.outputStream.flush()
        }

        override fun close() {
            // Time for the last bytes to leave before the link goes.
            Thread.sleep(500)
            socket.close()
        }
    }
}
