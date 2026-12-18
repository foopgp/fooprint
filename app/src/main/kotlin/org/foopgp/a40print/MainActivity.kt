package org.foopgp.a40print

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView

/**
 * One page: whether the printer is there, how dark it prints, a test page,
 * and a file to print -- chosen here, or shared from another application.
 * Everything else prints through Android's own "Print" menu.
 */
class MainActivity : Activity() {

    private lateinit var status: TextView
    private lateinit var printerLine: TextView
    private lateinit var densityLine: TextView
    private var busy = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        fun text(size: Float, bold: Boolean = false) = TextView(this).apply {
            textSize = size
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setPadding(0, pad / 2, 0, pad / 2)
        }.also { column.addView(it) }

        text(22f, bold = true).text = getString(R.string.app_name)
        printerLine = text(16f)
        densityLine = text(16f)
        val density = SeekBar(this).apply {
            max = 5
            progress = Settings.density(this@MainActivity)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                    Settings.setDensity(this@MainActivity, value)
                    showDensity()
                }
                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) = Unit
            })
        }
        column.addView(density)
        column.addView(Button(this).apply {
            text = getString(R.string.choose_file)
            setOnClickListener {
                startActivityForResult(
                    Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/pdf", "image/*")),
                    PICK,
                )
            }
        })
        column.addView(Button(this).apply {
            text = getString(R.string.test_page)
            setOnClickListener { print(null) }
        })
        status = text(16f)
        text(14f).text = getString(R.string.how_to)

        val scroll = ScrollView(this).apply { addView(column) }
        // Edge to edge since Android 15: the page keeps clear of the bars itself.
        scroll.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars())
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            }
            insets
        }
        setContentView(scroll)
        showDensity()
        handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onResume() {
        super.onResume()
        showPrinter()
    }

    @Deprecated("The platform's own, without AndroidX")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == PICK && resultCode == RESULT_OK) data?.data?.let { print(it) }
    }

    private fun handle(intent: Intent?) {
        showPrinter()
        val uri: Uri? = when (intent?.action) {
            Intent.ACTION_SEND -> if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            Intent.ACTION_VIEW -> intent.data
            else -> null
        }
        // Once: turning the phone must not print it again.
        intent?.action = null
        uri?.let { print(it) }
    }

    private fun showDensity() {
        densityLine.text = getString(R.string.density, Settings.density(this))
    }

    private fun showPrinter() {
        val found = UsbPrinter.plugged(this).firstOrNull()
        printerLine.text = if (found == null) {
            getString(R.string.no_printer)
        } else {
            getString(R.string.printer_found, listOfNotNull(found.manufacturerName, found.productName).joinToString(" ").ifBlank { found.deviceName })
        }
    }

    private fun say(text: String) = runOnUiThread { status.text = text }

    /** [uri] null prints the test page. */
    private fun print(uri: Uri?) {
        if (busy) return say(getString(R.string.busy))
        val device = UsbPrinter.plugged(this).firstOrNull() ?: return say(getString(R.string.no_printer))
        val what = uri?.let { nameOf(it) } ?: getString(R.string.test_page)
        busy = true
        say(getString(R.string.printing, what))
        UsbPrinter.open(this, device) { printer ->
            if (printer == null) {
                busy = false
                return@open say(getString(R.string.usb_refused))
            }
            val density = Settings.density(this)
            Thread {
                val failed = runCatching {
                    when {
                        uri == null -> printer.send(Xpp.page(Pages.test(getString(R.string.test_line, density)), density))
                        isPdf(uri) -> contentResolver.openFileDescriptor(uri, "r")!!.use { fd ->
                            Pages.pdf(fd) { i, n, raster ->
                                say(getString(R.string.printing_page, what, i + 1, n))
                                printer.send(Xpp.page(raster, density))
                            }
                        }
                        else -> printer.send(Xpp.page(Pages.image(this, uri), density))
                    }
                }.exceptionOrNull()
                busy = false
                say(if (failed == null) getString(R.string.printed, what) else getString(R.string.failed, failed.message ?: failed.toString()))
            }.start()
        }
    }

    private fun isPdf(uri: Uri): Boolean =
        contentResolver.getType(uri) == "application/pdf" || uri.path.orEmpty().endsWith(".pdf", ignoreCase = true)

    private fun nameOf(uri: Uri): String =
        runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment ?: "?"

    private companion object {
        const val PICK = 1
    }
}
