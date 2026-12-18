package org.foopgp.fooprint

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class XppTest {

    private fun hex(b: ByteArray) = b.joinToString("") { "%02X".format(it) }

    /** The sequence of XPP-protocol.md, byte for byte. */
    @Test fun `a page is init, density, image, feed and end`() {
        val bits = ByteArray(2 * 3) { (it + 1).toByte() }
        val out = Xpp.page(Xpp.Raster(2, 3, bits), density = 4)
        assertEquals(
            "10FFFE01" + "00".repeat(12) + "10FF100004" + "1D76300002000300" + "010203040506" + "1B4A50" + "10FFFE45",
            hex(out),
        )
    }

    @Test fun `a tall page goes in blocks of 255 rows at most`() {
        val rows = 600
        val out = Xpp.page(Xpp.Raster(1, rows, ByteArray(rows)))
        val h = hex(out)
        assertEquals(listOf(255, 255, 90), Regex("1D763000010(0)([0-9A-F]{2})00").findAll(h).map { it.groupValues[2].toInt(16) }.toList())
        assertEquals(16 + 5 + 3 * 8 + rows + 3 + 4, out.size)
    }

    /** Over Bluetooth: an init before each block, then the rows one by one, the same bytes otherwise. */
    @Test fun `the pieces are the page a row at a time`() {
        val rows = 300
        val raster = Xpp.Raster(2, rows, ByteArray(2 * rows) { it.toByte() })
        val pieces = Xpp.pieces(raster, density = 3).toList()
        // Two blocks: init, header, rows; then feed and end.
        assertEquals(2 + 255 + 2 + 45 + 1, pieces.size)
        assertEquals("10FFFE01" + "00".repeat(12) + "10FF100003", hex(pieces[0]))
        assertEquals("1D76300002000000".replaceRange(12, 14, "FF"), hex(pieces[1]))
        assertEquals("0001", hex(pieces[2]))
        assertEquals("1D76300002002D00", hex(pieces[258]))
        assertEquals("1B4A50" + "10FFFE45", hex(pieces.last()))
        val rowsSent = pieces.filter { it.size == 2 }.flatMap { it.toList() }.toByteArray()
        assertArrayEquals(raster.bits, rowsSent)
    }

    @Test fun `density is kept between 0 and 5`() {
        val out = Xpp.page(Xpp.Raster(1, 1, ByteArray(1)), density = 9)
        assertEquals(5, out[16 + 4].toInt())
    }

    @Test fun `white is no dot, black is one, leftmost in the high bit`() {
        val grey = intArrayOf(0, 255, 255, 255, 255, 255, 255, 255, 0)
        val r = Dither.toRaster(grey, 9, 1)
        assertEquals(2, r.rowBytes)
        assertArrayEquals(byteArrayOf(0x80.toByte(), 0x80.toByte()), r.bits)
    }

    @Test fun `a mid grey prints about half its dots`() {
        val w = 64
        val h = 64
        val r = Dither.toRaster(IntArray(w * h) { 128 }, w, h)
        val black = r.bits.sumOf { Integer.bitCount(it.toInt() and 0xFF) }
        assertEquals(w * h / 2.0, black.toDouble(), w * h * 0.05)
    }

    @Test fun `A4 is as CUPS sizes it, within the head`() {
        assertEquals(1678, Pages.A4_WIDTH)
        assertEquals(2374, Pages.A4_HEIGHT)
    }
}
