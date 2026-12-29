package app.prismo.imagefx

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/** Digital distortion. */
object MotionFx {

    /** Digital corruption: torn horizontal slices, split colour channels and blocky artefacts. */
    fun glitch(src: Image, amount: Float, seed: Int = 23): Image {
        if (amount <= 0f) return src
        val w = src.width
        val h = src.height
        val out = src.copy()
        val rnd = Random(seed)
        val d = src.longEdge
        val bands = 3 + (amount * 16).toInt()
        repeat(bands) {
            val bandH = max(1, (d * (0.004f + rnd.nextFloat() * 0.045f)).toInt())
            val y0 = rnd.nextInt(h)
            val shift = ((rnd.nextFloat() - 0.5f) * amount * d * 0.14f).toInt()
            val split = rnd.nextFloat() < 0.5f
            val split2 = if (split) max(1, (amount * d * 0.012f).toInt()) else 0
            for (y in y0 until min(h, y0 + bandH)) {
                val row = y * w
                for (x in 0 until w) {
                    val sx = Math.floorMod(x - shift, w)
                    if (split) {
                        val rx = Math.floorMod(sx - split2, w)
                        val bx = Math.floorMod(sx + split2, w)
                        out.pixels[row + x] = rgb(
                            red(src.pixels[row + rx]), green(src.pixels[row + sx]), blue(src.pixels[row + bx]),
                        )
                    } else {
                        out.pixels[row + x] = src.pixels[row + sx]
                    }
                }
            }
        }
        // A few posterized blocks, like a corrupted video frame.
        val blocks = (amount * 7).roundToInt()
        repeat(blocks) {
            val bw = max(2, (d * (0.03f + rnd.nextFloat() * 0.12f)).toInt())
            val bh = max(2, (d * (0.01f + rnd.nextFloat() * 0.04f)).toInt())
            val bx = rnd.nextInt(max(1, w - bw))
            val by = rnd.nextInt(max(1, h - bh))
            val cell = max(2, bh / 2)
            for (y in by until min(h, by + bh)) {
                for (x in bx until min(w, bx + bw)) {
                    val p = src[min(w - 1, bx + (x - bx) / cell * cell), min(h - 1, by + (y - by) / cell * cell)]
                    out.pixels[y * w + x] = rgb(red(p) and 0xC0, green(p) and 0xC0, blue(p) and 0xC0)
                }
            }
        }
        return out
    }

    /** Prism split: colour channels offset in opposite directions with a faint double image. */
    fun prism(src: Image, amount: Float): Image {
        if (amount <= 0f) return src
        val w = src.width
        val h = src.height
        val o = max(1, (amount * src.longEdge * 0.018f).roundToInt())
        val out = IntArray(w * h)
        Parallel.rows(w, h) { y0, y1 -> for (y in y0 until y1) {
            for (x in 0 until w) {
                val rP = src.pixels[y * w + clampInt(x - o, 0, w - 1)]
                val bP = src.pixels[clampInt(y + o / 2, 0, h - 1) * w + clampInt(x + o, 0, w - 1)]
                val ghost = src.pixels[clampInt(y - o, 0, h - 1) * w + clampInt(x + 2 * o, 0, w - 1)]
                val base = rgb(red(rP), green(src.pixels[y * w + x]), blue(bP))
                out[y * w + x] = mixPixel(base, ghost, 0.18f * amount)
            }
        } }
        return Image(w, h, out)
    }
}
