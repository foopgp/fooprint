package org.foopgp.fooprint

import java.io.ByteArrayOutputStream

/**
 * The PeriPage A40's own protocol, "XPP", as the CUPS filter of
 * printer-driver-peripage-a40 writes it (XPP-protocol.md there), and as
 * bitrate16/peripage-python sends it over Bluetooth.
 */
object Xpp {

    /** The print head: 1728 dots, 216 bytes a row, at 203 dpi. */
    const val HEAD_DOTS = 1728
    const val DPI = 203
    const val DEFAULT_DENSITY = 4

    /** GS v 0 says its height in one byte. */
    private const val MAX_CHUNK_ROWS = 255

    /** A page, one bit a dot, 1 = black, the leftmost dot in the high bit. */
    class Raster(val rowBytes: Int, val rows: Int, val bits: ByteArray) {
        init {
            require(rowBytes in 1..HEAD_DOTS / 8) { "row of $rowBytes bytes" }
            require(bits.size == rowBytes * rows) { "bits" }
        }
    }

    private val INIT = byteArrayOf(0x10, 0xFF.toByte(), 0xFE.toByte(), 0x01) + ByteArray(12)
    private val FEED = byteArrayOf(0x1B, 0x4A, 0x50)
    private val END = byteArrayOf(0x10, 0xFF.toByte(), 0xFE.toByte(), 0x45)

    private fun density(level: Int) = byteArrayOf(0x10, 0xFF.toByte(), 0x10, 0x00, level.coerceIn(0, 5).toByte())

    private fun header(rowBytes: Int, rows: Int) =
        byteArrayOf(0x1D, 0x76, 0x30, 0x00, rowBytes.toByte(), 0x00, rows.toByte(), 0x00)

    /** One page, from init to end of print, in one piece: what goes down USB. */
    fun page(raster: Raster, density: Int = DEFAULT_DENSITY): ByteArray {
        val out = ByteArrayOutputStream(raster.bits.size + 64)
        out.write(INIT)
        out.write(density(density))
        var y = 0
        while (y < raster.rows) {
            val rows = minOf(MAX_CHUNK_ROWS, raster.rows - y)
            out.write(header(raster.rowBytes, rows))
            out.write(raster.bits, y * raster.rowBytes, rows * raster.rowBytes)
            y += rows
        }
        // About 80 dots, for the sheet to clear the head.
        out.write(FEED)
        out.write(END)
        return out.toByteArray()
    }

    /**
     * The same page in pieces, a row at a time, as peripage-python sends it
     * over Bluetooth, where nothing holds the sender back and the printer's
     * buffer overflows: each block starts from an init, and every row is as
     * wide as the head, padded with white.
     */
    fun pieces(raster: Raster, density: Int = DEFAULT_DENSITY): Sequence<ByteArray> = sequence {
        val wide = HEAD_DOTS / 8
        var y = 0
        while (y < raster.rows) {
            val rows = minOf(MAX_CHUNK_ROWS, raster.rows - y)
            yield(INIT + density(density))
            yield(header(wide, rows))
            for (r in y until y + rows) {
                val row = ByteArray(wide)
                System.arraycopy(raster.bits, r * raster.rowBytes, row, 0, raster.rowBytes)
                yield(row)
            }
            y += rows
        }
        yield(FEED + END)
    }
}
