package org.foopgp.fooprint

import java.io.ByteArrayOutputStream

/**
 * The PeriPage A40's own protocol, "XPP", as the CUPS filter of
 * printer-driver-peripage-a40 writes it (docs/XPP-protocol.md there).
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

    /** One page, from init to end of print, as the filter sends it. */
    fun page(raster: Raster, density: Int = DEFAULT_DENSITY): ByteArray {
        val out = ByteArrayOutputStream(raster.bits.size + 64)
        out.write(byteArrayOf(0x10, 0xFF.toByte(), 0xFE.toByte(), 0x01) + ByteArray(12))
        out.write(byteArrayOf(0x10, 0xFF.toByte(), 0x10, 0x00, density.coerceIn(0, 5).toByte()))
        var y = 0
        while (y < raster.rows) {
            val rows = minOf(MAX_CHUNK_ROWS, raster.rows - y)
            out.write(byteArrayOf(0x1D, 0x76, 0x30, 0x00, raster.rowBytes.toByte(), 0x00, rows.toByte(), 0x00))
            out.write(raster.bits, y * raster.rowBytes, rows * raster.rowBytes)
            y += rows
        }
        // About 80 dots, for the sheet to clear the head.
        out.write(byteArrayOf(0x1B, 0x4A, 0x50))
        out.write(byteArrayOf(0x10, 0xFF.toByte(), 0xFE.toByte(), 0x45))
        return out.toByteArray()
    }
}
