package uk.tomlowndes.pocketprinter.print

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect

/**
 * Four photos stacked into one strip, the width of the print head. Each frame is a centred 4:3 crop.
 * The strip is one bitmap, so it prints as one job with no second connection.
 */
object BoothStrip {
    const val FRAMES = 4
    private const val FRAME_W = 400
    private const val FRAME_H = 300
    private const val GAP = 20
    private const val TOP = 40
    private const val BOTTOM = 120

    fun compose(frames: List<Bitmap>): Bitmap {
        val pad = (EscPos.WIDTH - FRAME_W) / 2
        val height = TOP + frames.size * FRAME_H + (frames.size - 1) * GAP + BOTTOM
        val out = Bitmap.createBitmap(EscPos.WIDTH, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)

        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        val edge = Paint().apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f
            color = Color.BLACK
        }

        frames.forEachIndexed { i, frame ->
            var cw = frame.width
            var ch = frame.width * 3 / 4
            if (ch > frame.height) {
                ch = frame.height
                cw = ch * 4 / 3
            }
            val src = Rect((frame.width - cw) / 2, (frame.height - ch) / 2, (frame.width + cw) / 2, (frame.height + ch) / 2)
            val top = TOP + i * (FRAME_H + GAP)
            val dst = Rect(pad, top, pad + FRAME_W, top + FRAME_H)
            canvas.drawBitmap(frame, src, dst, paint)
            canvas.drawRect(dst, edge)
        }
        return out
    }
}
