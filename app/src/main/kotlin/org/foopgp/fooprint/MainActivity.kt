package org.foopgp.fooprint

import android.Manifest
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
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView

/**
 * One page: which printer, how dark it prints, a test page, and a file to
 * print -- chosen here, or shared from another application. Everything else
 * prints through Android's own "Print" menu.
 */
class MainActivity : Activity() {

    private lateinit var status: TextView
    private lateinit var printerLine: TextView
    private lateinit var choices: RadioGroup
    private lateinit var densityLine: TextView
    private var ports: List<Port> = emptyList()
    /** Each radio button's id, given by the platform: an id of 0 left them unable to be checked. */
    private var byButton: Map<Int, Port> = emptyMap()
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
        choices = RadioGroup(this).also { column.addView(it) }
        choices.setOnCheckedChangeListener { _, checked ->
            byButton[checked]?.let { Settings.setPrinter(this, it.id) }
        }
        densityLine = text(16f)
        column.addView(SeekBar(this).apply {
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
        })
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
        // The store asks for a privacy policy reachable from the application: it is the application's own page, in its language.
        column.addView(Button(this).apply {
            text = getString(R.string.privacy_policy)
            setOnClickListener { runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(privacyPage()))) } }
        })

        val scroll = ScrollView(this).apply { addView(column) }
        // Edge to edge since Android 15: the page keeps clear of the bars itself.
        scroll.setOnApplyWindowInsetsListener { v, insets -> Insets.pad(v, insets) }
        setContentView(scroll)
        showDensity()
        if (!Ports.bluetoothAllowed(this) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), ASK_BLUETOOTH)
        }
        handle(intent)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        showPrinters()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onResume() {
        super.onResume()
        showPrinters()
    }

    @Deprecated("The platform's own, without AndroidX")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == PICK && resultCode == RESULT_OK) data?.data?.let { print(it) }
    }

    private fun handle(intent: Intent?) {
        showPrinters()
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

    /** The site serves English at its root and every other language under its own tag. */
    private fun privacyPage(): String {
        val tag = getString(R.string.language_tag)
        return "https://foodjis.foopgp.org" + (if (tag == "en") "" else "/$tag") + "/fooprint/"
    }

    private fun showDensity() {
        densityLine.text = getString(R.string.density, Settings.density(this))
    }

    private fun showPrinters() {
        ports = Ports.all(this)
        choices.removeAllViews()
        printerLine.text = when {
            ports.isNotEmpty() -> getString(R.string.printers)
            Ports.bluetoothAllowed(this) -> getString(R.string.no_printer)
            else -> getString(R.string.no_printer_bluetooth_refused)
        }
        val chosen = Settings.printer(this)
        byButton = ports.associateBy { port ->
            val button = RadioButton(this).apply {
                id = android.view.View.generateViewId()
                text = if (port is Port.Usb) port.name else getString(R.string.via_bluetooth, port.name)
            }
            choices.addView(button)
            button.id
        }
        (byButton.entries.firstOrNull { it.value.id == chosen } ?: byButton.entries.firstOrNull())
            ?.let { choices.check(it.key) }
    }

    private fun chosen(): Port? = byButton[choices.checkedRadioButtonId] ?: ports.firstOrNull()

    private fun say(text: String) = runOnUiThread { status.text = text }

    /** [uri] null prints the test page. */
    private fun print(uri: Uri?) {
        if (busy) return say(getString(R.string.busy))
        val port = chosen() ?: return say(getString(R.string.no_printer))
        val what = uri?.let { nameOf(it) } ?: getString(R.string.test_page)
        busy = true
        say(getString(R.string.printing, what))
        Ports.permit(this, port) { allowed ->
            if (!allowed) {
                busy = false
                return@permit say(getString(R.string.access_refused))
            }
            val density = Settings.density(this)
            Thread {
                val failed = runCatching {
                    Ports.connect(this, port).use { link ->
                        when {
                            uri == null -> Ports.print(link, Pages.test(getString(R.string.test_line, density)), density)
                            isPdf(uri) -> contentResolver.openFileDescriptor(uri, "r")!!.use { fd ->
                                Pages.pdf(fd) { i, n, raster ->
                                    say(getString(R.string.printing_page, what, i + 1, n))
                                    Ports.print(link, raster, density)
                                }
                            }
                            else -> Ports.print(link, Pages.image(this, uri), density)
                        }
                    }
                }.exceptionOrNull()
                busy = false
                failed?.let { android.util.Log.w(TAG, "print to ${port.id} failed", it) }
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
        const val ASK_BLUETOOTH = 2
        const val TAG = "fooprint"
    }
}

/** Apart, so that Android 10 does not meet WindowInsets.Type while loading the page. */
private object Insets {
    fun pad(v: android.view.View, insets: WindowInsets): WindowInsets {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
        }
        return insets
    }
}
