package org.foopgp.a40print

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import kotlin.math.roundToInt

/**
 * What is printed, made into the printer's rasters: PDF pages at 203 dpi,
 * an image fitted to an A4 sheet.
 */
object Pages {

    /** A4 in dots: 595 × 842 points at 203 dpi, as CUPS sizes it for this printer. */
    val A4_WIDTH = dots(595f)
    val A4_HEIGHT = dots(842f)

    private fun dots(points: Float) = (points * Xpp.DPI / 72f).roundToInt()

    /** Each page of a PDF, one at a time: a page in memory is 16 MB. */
    fun pdf(file: ParcelFileDescriptor, each: (index: Int, count: Int, raster: Xpp.Raster) -> Unit) {
        PdfRenderer(file).use { pdf ->
            for (i in 0 until pdf.pageCount) {
                val raster = pdf.openPage(i).use { page ->
                    // At 203 dpi, shrunk only if wider than the head.
                    var w = dots(page.width.toFloat())
                    var h = dots(page.height.toFloat())
                    if (w > Xpp.HEAD_DOTS) {
                        h = h * Xpp.HEAD_DOTS / w
                        w = Xpp.HEAD_DOTS
                    }
                    val bitmap = white(w, h)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                    rasterOf(bitmap)
                }
                each(i, pdf.pageCount, raster)
            }
        }
    }

    /**
     * An image on an A4 sheet: as wide as it can be, turned a quarter when it
     * is wider than tall, so that a landscape photograph fills the sheet.
     */
    fun image(context: Context, uri: Uri): Xpp.Raster {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, bounds) }
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "not an image" }
        val turn = bounds.outWidth > bounds.outHeight
        val longSide = maxOf(bounds.outWidth, bounds.outHeight)
        var sample = 1
        while (longSide / (sample * 2) >= A4_HEIGHT) sample *= 2
        val source = context.contentResolver.openInputStream(uri).use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: throw IllegalArgumentException("not an image")
        val sw = if (turn) source.height else source.width
        val sh = if (turn) source.width else source.height
        val scale = minOf(A4_WIDTH.toFloat() / sw, A4_HEIGHT.toFloat() / sh)
        val w = (sw * scale).roundToInt().coerceAtLeast(1)
        val h = (sh * scale).roundToInt().coerceAtLeast(1)
        val sheet = white(A4_WIDTH, h)
        val m = Matrix().apply {
            if (turn) {
                postRotate(90f)
                postTranslate(source.height.toFloat(), 0f)
            }
            postScale(scale, scale)
            postTranslate(((A4_WIDTH - w) / 2).toFloat(), 0f)
        }
        Canvas(sheet).drawBitmap(source, m, Paint(Paint.FILTER_BITMAP_FLAG))
        source.recycle()
        return rasterOf(sheet)
    }

    /** A page to see the printer work: a frame, a ruler, greys and a line of text. */
    fun test(title: String): Xpp.Raster {
        val w = A4_WIDTH
        val h = dots(200f)
        val bitmap = white(w, h)
        val c = Canvas(bitmap)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; style = Paint.Style.STROKE; strokeWidth = 4f }
        c.drawRect(2f, 2f, w - 2f, h - 2f, p)
        // One mark a centimetre, longer every five.
        val cm = Xpp.DPI / 2.54f
        var x = 0f
        var i = 0
        while (x < w) {
            c.drawLine(x, 0f, x, if (i % 5 == 0) 60f else 30f, p)
            x += cm
            i++
        }
        p.style = Paint.Style.FILL
        for (k in 0 until 8) {
            p.color = Color.rgb(k * 255 / 7, k * 255 / 7, k * 255 / 7)
            c.drawRect(40f + k * 200f, 120f, 220f + k * 200f, 260f, p)
        }
        p.color = Color.BLACK
        p.textSize = 64f
        c.drawText(title, 40f, 400f, p)
        return rasterOf(bitmap)
    }

    private fun white(w: Int, h: Int): Bitmap =
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }

    /** Recycles [bitmap]. */
    private fun rasterOf(bitmap: Bitmap): Xpp.Raster {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        bitmap.recycle()
        for (i in pixels.indices) {
            val c = pixels[i]
            // Luma, transparency over white.
            val a = c ushr 24
            val l = (299 * ((c shr 16) and 0xFF) + 587 * ((c shr 8) and 0xFF) + 114 * (c and 0xFF)) / 1000
            pixels[i] = (l * a + 255 * (255 - a)) / 255
        }
        return Dither.toRaster(pixels, w, h)
    }
}
