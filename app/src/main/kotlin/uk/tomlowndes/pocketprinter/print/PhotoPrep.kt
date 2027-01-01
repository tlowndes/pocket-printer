package uk.tomlowndes.pocketprinter.print

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.net.Uri

/**
 * How a photo is toned before it's dithered. The printer is 1-bit, so these change how much of the
 * photo comes out black.
 */
enum class Filter(val label: String, private val tone: (Double) -> Double) {
    NORMAL("Normal", { it }),
    PUNCHY("Punchy", { v -> ((v - 0.5) * 1.35 + 0.5).coerceIn(0.0, 1.0) }),
    SOFT("Soft", { v -> 0.06 + v * 0.88 }),
    FADED("Faded", { v -> Math.pow(v, 0.75) }),
    NOIR("Noir", { v -> Math.pow(((v - 0.5) * 1.6 + 0.5).coerceIn(0.0, 1.0), 1.2) });

    /** Grey level (0..255) to toned level. */
    internal fun table(): IntArray = IntArray(256) { i ->
        Math.round(tone(i / 255.0) * 255).toInt().coerceIn(0, 255)
    }
}

/** A photo ready to print: the dithered bits, plus a preview of exactly what the paper will show. */
class PhotoJob(val bits: ByteArray, val bytesPerRow: Int, val height: Int, val preview: Bitmap)

/** Photo pipeline: decode, crop, resize to the print width, tone, grey, dither. */
object PhotoPrep {
    /** Longest side kept on decode: plenty for a sharp 576 px print, without holding a 12 MP photo in memory. */
    private const val DECODE_MAX = 1152

    /** Tallest print, so a very long shot doesn't take ages. Anything taller is cut at the bottom. */
    const val MAX_HEIGHT = 1600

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

    /** Crops to a centred square when [square], then tones, greys and dithers. */
    fun prepare(source: Bitmap, square: Boolean, filter: Filter): PhotoJob {
        val img = if (square) {
            val side = minOf(source.width, source.height)
            Bitmap.createBitmap(source, (source.width - side) / 2, (source.height - side) / 2, side, side)
        } else {
            source
        }
        return toJob(img, filter)
    }

    /** Scales [img] to [EscPos.WIDTH] and turns it into print bits. Used for photos and booth strips alike. */
    fun toJob(img: Bitmap, filter: Filter): PhotoJob {
        val w = EscPos.WIDTH
        val scaledHeight = maxOf(1, Math.round(img.height * w / img.width.toFloat()))
        val scaled = if (img.width == w) img else Bitmap.createScaledBitmap(img, w, scaledHeight, true)
        val h = minOf(scaled.height, MAX_HEIGHT)

        val pixels = IntArray(w * h)
        scaled.getPixels(pixels, 0, w, 0, 0, w, h)

        // Grey on white: transparent pixels become paper, then luma (ITU-R 601 weights), then the filter.
        val lut = filter.table()
        val grey = IntArray(w * h)
        for (i in pixels.indices) {
            val c = pixels[i]
            val a = (c ushr 24) and 0xFF
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            val luma = (r * 299 + g * 587 + b * 114) / 1000
            grey[i] = lut[(luma * a + 255 * (255 - a)) / 255]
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
