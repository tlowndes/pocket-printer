package uk.tomlowndes.pocketprinter.print

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.net.Uri

/** A photo ready to print: the dithered bits, plus a preview of exactly what the paper will show. */
class PhotoJob(val bits: ByteArray, val bytesPerRow: Int, val height: Int, val preview: Bitmap)

/** Photo pipeline: decode, crop, resize to the print width, grey, dither. */
object PhotoPrep {
    /** Longest side kept on decode: plenty for a sharp 576 px print, without holding a 12 MP photo in memory. */
    private const val DECODE_MAX = 1152

    /** Tallest print, so a very long shot doesn't take ages. Anything taller is cut at the bottom. */
    private const val MAX_HEIGHT = 1600

    /** Decodes [uri] once, with its rotation applied, at a size we can resize from. */
    fun decode(ctx: Context, uri: Uri): Bitmap {
        val source = ImageDecoder.createSource(ctx.contentResolver, uri)
        return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val s = info.size
            val scale = minOf(1f, DECODE_MAX.toFloat() / maxOf(s.width, s.height))
            decoder.setTargetSize(
                (s.width * scale).toInt().coerceAtLeast(1),
                (s.height * scale).toInt().coerceAtLeast(1),
            )
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    }

    /** Crops to a centred square when [square] is set, scales to [EscPos.WIDTH], greys and dithers. */
    fun prepare(source: Bitmap, square: Boolean): PhotoJob {
        val img = if (square) {
            val side = minOf(source.width, source.height)
            Bitmap.createBitmap(source, (source.width - side) / 2, (source.height - side) / 2, side, side)
        } else source

        val w = EscPos.WIDTH
        val scaledHeight = maxOf(1, Math.round(img.height * w / img.width.toFloat()))
        val scaled = if (img.width == w) img else Bitmap.createScaledBitmap(img, w, scaledHeight, true)
        val h = minOf(scaled.height, MAX_HEIGHT)

        val pixels = IntArray(w * h)
        scaled.getPixels(pixels, 0, w, 0, 0, w, h)

        // Grey on white: transparent pixels become paper, then luma (ITU-R 601 weights).
        val grey = IntArray(w * h)
        for (i in pixels.indices) {
            val c = pixels[i]
            val a = (c ushr 24) and 0xFF
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            val luma = (r * 299 + g * 587 + b * 114) / 1000
            grey[i] = (luma * a + 255 * (255 - a)) / 255
        }

        val bits = EscPos.bits(grey, w, h)
        val bpr = (w + 7) / 8

        // The preview is drawn from the bits, so what you see is what comes out of the printer.
        val out = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val on = (bits[y * bpr + (x shr 3)].toInt() shr (7 - (x and 7))) and 1
            out[y * w + x] = if (on == 1) Color.BLACK else Color.WHITE
        }
        val preview = Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
        return PhotoJob(bits, bpr, h, preview)
    }
}
