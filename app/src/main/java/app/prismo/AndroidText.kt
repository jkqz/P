package app.prismo

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import app.prismo.imagefx.TextFont
import app.prismo.imagefx.TextLayer
import app.prismo.imagefx.TextPatch
import app.prismo.imagefx.TextRasterizer
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Draws the letters of text layers with the phone's own fonts. */
object AndroidText : TextRasterizer {

    private fun paint(layer: TextLayer, width: Int, height: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = when (layer.font) {
            TextFont.BOLD -> Typeface.create("sans-serif-black", Typeface.NORMAL)
            TextFont.CONDENSED -> Typeface.create("sans-serif-condensed", Typeface.BOLD)
            TextFont.SERIF -> Typeface.create("serif", Typeface.BOLD)
            TextFont.MONO -> Typeface.create("monospace", Typeface.BOLD)
            TextFont.SCRIPT -> Typeface.create("cursive", Typeface.BOLD)
        }
        textSize = layer.emPixels(width, height)
        textAlign = Paint.Align.CENTER
        color = Color.WHITE
    }

    /** Width and height of the text in pixels, before it is turned. */
    fun measure(layer: TextLayer, width: Int, height: Int): Pair<Float, Float> {
        val paint = paint(layer, width, height)
        val lines = layer.text.split('\n')
        return lines.maxOf { paint.measureText(it) } to paint.fontSpacing * lines.size
    }

    override fun rasterize(layer: TextLayer, width: Int, height: Int): TextPatch? {
        if (layer.text.isBlank()) return null
        val paint = paint(layer, width, height)
        val (tw, th) = measure(layer, width, height)
        val em = paint.textSize
        val rad = Math.toRadians(layer.rotation.toDouble())
        val c = abs(cos(rad)).toFloat()
        val s = abs(sin(rad)).toFloat()
        // Slanted and swashy letters poke out of their measured box a little.
        val halfW = (tw * c + th * s) / 2f + em * 0.25f
        val halfH = (tw * s + th * c) / 2f + em * 0.25f
        val cx = layer.x * width
        val cy = layer.y * height
        // Keep only what is on the picture, plus enough around it for the glow to reach in.
        val left = floor(max(cx - halfW, -em)).toInt()
        val top = floor(max(cy - halfH, -em)).toInt()
        val right = ceil(min(cx + halfW, width + em)).toInt()
        val bottom = ceil(min(cy + halfH, height + em)).toInt()
        val w = right - left
        val h = bottom - top
        if (w <= 0 || h <= 0) return null

        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8)
        val canvas = Canvas(bitmap)
        canvas.translate(cx - left, cy - top)
        canvas.rotate(layer.rotation)
        val metrics = paint.fontMetrics
        layer.text.split('\n').forEachIndexed { i, line ->
            val lineTop = -th / 2f + paint.fontSpacing * i
            canvas.drawText(line, 0f, lineTop + (paint.fontSpacing - metrics.descent - metrics.ascent) / 2f, paint)
        }
        val stride = bitmap.rowBytes
        val bytes = ByteArray(stride * h)
        bitmap.copyPixelsToBuffer(ByteBuffer.wrap(bytes))
        bitmap.recycle()
        val coverage = FloatArray(w * h) { i -> (bytes[i / w * stride + i % w].toInt() and 0xFF) / 255f }
        return TextPatch(left, top, w, h, coverage, tw, th)
    }
}
