package org.foopgp.a40print

/**
 * Grey to one bit a dot. A thermal head prints black or nothing: greys,
 * photographs and the anti-aliased edges of letters become a pattern of
 * dots, by Floyd-Steinberg error diffusion.
 */
object Dither {

    /**
     * [grey] holds width × height values, 0 black to 255 white, row by row.
     * Returns rows of ceil(width / 8) bytes, 1 = black, leftmost dot in the
     * high bit.
     */
    fun toRaster(grey: IntArray, width: Int, height: Int): Xpp.Raster {
        require(grey.size == width * height) { "grey" }
        val rowBytes = (width + 7) / 8
        val bits = ByteArray(rowBytes * height)
        // Two rows of error, in sixteenths, the current one and the next.
        var here = IntArray(width + 2)
        var next = IntArray(width + 2)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val wanted = grey[y * width + x] + here[x + 1] / 16
                val black = wanted < 128
                val error = wanted - if (black) 0 else 255
                if (black) {
                    val at = y * rowBytes + x / 8
                    bits[at] = (bits[at].toInt() or (0x80 ushr (x % 8))).toByte()
                }
                here[x + 2] += error * 7
                next[x] += error * 3
                next[x + 1] += error * 5
                next[x + 2] += error
            }
            val done = here
            here = next
            next = done.also { it.fill(0) }
        }
        return Xpp.Raster(rowBytes, height, bits)
    }
}
