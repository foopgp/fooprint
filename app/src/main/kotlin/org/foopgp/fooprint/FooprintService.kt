package org.foopgp.fooprint

import android.os.Handler
import android.os.Looper
import android.print.PrintAttributes
import android.print.PrinterCapabilitiesInfo
import android.print.PrinterId
import android.print.PrinterInfo
import android.printservice.PrintJob
import android.printservice.PrintService
import android.printservice.PrinterDiscoverySession
import java.io.File

/**
 * The printers in Android's own "Print" menu: any application that prints
 * hands us a PDF, which goes to the printer page by page.
 */
class FooprintService : PrintService() {

    private val main = Handler(Looper.getMainLooper())

    /** Jobs asked to stop: a PrintJob is only touched on the main thread, this is read from the printing one. */
    private val stopped: MutableSet<android.print.PrintJobId> = java.util.Collections.synchronizedSet(mutableSetOf())

    override fun onCreatePrinterDiscoverySession(): PrinterDiscoverySession = Discovery()

    override fun onRequestCancelPrintJob(job: PrintJob) {
        // Between two pages: a page half sent would leave the sheet half printed.
        stopped += job.id
        if (!job.isStarted) job.cancel()
    }

    override fun onPrintJobQueued(job: PrintJob) {
        val wanted = job.info.printerId?.localId
        val device = UsbPrinter.plugged(this).firstOrNull { it.deviceName == wanted }
            ?: return job.fail(getString(R.string.no_printer)).let { }
        val data = job.document.data ?: return job.fail(getString(R.string.print_failed)).let { }
        // The document is read here, on the main thread's word, and kept in a
        // file of our own: the descriptor belongs to the job, and the job is
        // only touched from the main thread.
        val pdf = File.createTempFile("job", ".pdf", cacheDir)
        try {
            android.os.ParcelFileDescriptor.AutoCloseInputStream(data).use { input ->
                pdf.outputStream().use { input.copyTo(it) }
            }
        } catch (e: Exception) {
            pdf.delete()
            job.fail(e.message)
            return
        }
        job.start()
        val id = job.id
        val density = Settings.density(this)
        UsbPrinter.open(this, device) { printer ->
            if (printer == null) {
                pdf.delete()
                return@open job.fail(getString(R.string.usb_refused)).let { }
            }
            Thread {
                val failed = runCatching {
                    android.os.ParcelFileDescriptor.open(pdf, android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                        Pages.pdf(fd) { _, _, raster ->
                            if (id in stopped) throw InterruptedException()
                            printer.send(Xpp.page(raster, density))
                        }
                    }
                }.exceptionOrNull()
                pdf.delete()
                main.post {
                    stopped -= id
                    when {
                        job.isCancelled -> Unit
                        failed == null -> job.complete()
                        failed is InterruptedException -> job.cancel()
                        else -> job.fail(failed.message ?: getString(R.string.print_failed))
                    }
                }
            }.start()
        }
    }

    private inner class Discovery : PrinterDiscoverySession() {

        private fun info(id: PrinterId, name: String, withCapabilities: Boolean): PrinterInfo {
            val b = PrinterInfo.Builder(id, name, PrinterInfo.STATUS_IDLE)
            if (withCapabilities) {
                b.setCapabilities(
                    PrinterCapabilitiesInfo.Builder(id)
                        .addMediaSize(PrintAttributes.MediaSize.ISO_A4, true)
                        .addResolution(PrintAttributes.Resolution("203", "203 dpi", Xpp.DPI, Xpp.DPI), true)
                        .setColorModes(PrintAttributes.COLOR_MODE_MONOCHROME, PrintAttributes.COLOR_MODE_MONOCHROME)
                        .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
                        .build(),
                )
            }
            return b.build()
        }

        private fun current(): List<PrinterInfo> =
            UsbPrinter.plugged(this@FooprintService).map { device ->
                val name = listOfNotNull(device.manufacturerName, device.productName).joinToString(" ")
                    .ifBlank { getString(R.string.printer_name) }
                info(generatePrinterId(device.deviceName), name, false)
            }

        override fun onStartPrinterDiscovery(priorityList: List<PrinterId>) {
            val now = current()
            removePrinters(printers.map { it.id }.filter { id -> now.none { it.id == id } })
            addPrinters(now)
        }

        override fun onStopPrinterDiscovery() = Unit

        override fun onValidatePrinters(printerIds: List<PrinterId>) {
            addPrinters(current().filter { it.id in printerIds })
        }

        override fun onStartPrinterStateTracking(printerId: PrinterId) {
            val known = printers.firstOrNull { it.id == printerId } ?: return
            addPrinters(listOf(info(printerId, known.name, true)))
        }

        override fun onStopPrinterStateTracking(printerId: PrinterId) = Unit

        override fun onDestroy() = Unit
    }
}
