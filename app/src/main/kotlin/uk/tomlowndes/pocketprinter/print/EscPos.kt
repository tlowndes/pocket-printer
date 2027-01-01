package uk.tomlowndes.pocketprinter.print

import java.io.ByteArrayOutputStream

/** ESC/POS raster job (GS v 0) for the Phomemo M02 Pro. Bits go out 1 = black, most significant bit first. */
object EscPos {
    /** Print width in dots: the M02 Pro's 58 mm head. */
    const val WIDTH = 576

    /** Rows per GS v 0 block, small enough for the printer's buffer. */
    private const val BAND = 128

    /**
     * Grey levels (0 black .. 255 white, row by row, [width] wide) to 1-bit rows.
     * Floyd–Steinberg spreads the error, which is what makes a photo look like a photo on paper.
     */
    fun bits(grey: IntArray, width: Int, height: Int, threshold: Int = 128): ByteArray {
        val bpr = (width + 7) / 8
        val out = ByteArray(bpr * height)
        val err = FloatArray(grey.size) { grey[it].toFloat() }
        for (y in 0 until height) for (x in 0 until width) {
            val i = y * width + x
            val v = err[i]
            val black = v < threshold
            val idx = y * bpr + (x shr 3)
            if (black) out[idx] = (out[idx].toInt() or (0x80 ushr (x and 7))).toByte()
            val e = v - if (black) 0f else 255f
            if (x + 1 < width) err[i + 1] += e * 7 / 16
            if (y + 1 < height) {
                if (x > 0) err[i + width - 1] += e * 3 / 16
                err[i + width] += e * 5 / 16
                if (x + 1 < width) err[i + width + 1] += e / 16
            }
        }
        return out
    }

    /**
     * Reset, left align, the image in [BAND]-row blocks, then feed [feed] lines
     * so the last rows clear the tear bar before the printer is let go.
     */
    fun job(bits: ByteArray, bytesPerRow: Int, height: Int, feed: Int = 4): ByteArray {
        val out = ByteArrayOutputStream(bits.size + height / BAND * 8 + 16)
        out.write(byteArrayOf(0x1b, 0x40, 0x1b, 0x61, 0x00))
        var y = 0
        while (y < height) {
            val rows = minOf(BAND, height - y)
            out.write(
                byteArrayOf(
                    0x1d, 0x76, 0x30, 0x00,
                    (bytesPerRow and 0xFF).toByte(), (bytesPerRow shr 8).toByte(),
                    (rows and 0xFF).toByte(), (rows shr 8).toByte(),
                ),
            )
            out.write(bits, y * bytesPerRow, rows * bytesPerRow)
            y += rows
        }
        out.write(byteArrayOf(0x1b, 0x64, feed.toByte()))
        return out.toByteArray()
    }
}
