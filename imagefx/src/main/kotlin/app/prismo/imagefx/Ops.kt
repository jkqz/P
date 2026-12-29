package app.prismo.imagefx

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Low-level image operations shared by the effects. */
object Ops {

    /** Bilinear resize. Use [downsample] first when shrinking by a large factor. */
    fun resize(src: Image, newWidth: Int, newHeight: Int): Image {
        if (newWidth == src.width && newHeight == src.height) return src.copy()
        val out = IntArray(newWidth * newHeight)
        val sx = src.width.toFloat() / newWidth
        val sy = src.height.toFloat() / newHeight
        val maxX = src.width - 1
        val maxY = src.height - 1
        val p = src.pixels
        // Column positions are the same on every row, so work them out once.
        val xs0 = IntArray(newWidth)
        val xs1 = IntArray(newWidth)
        val txs = FloatArray(newWidth)
        for (x in 0 until newWidth) {
            val fx = ((x + 0.5f) * sx - 0.5f).coerceIn(0f, maxX.toFloat())
            xs0[x] = fx.toInt()
            xs1[x] = min(xs0[x] + 1, maxX)
            txs[x] = fx - xs0[x]
        }
        Parallel.rows(newWidth, newHeight) { ya, yb ->
            for (y in ya until yb) {
                val fy = ((y + 0.5f) * sy - 0.5f).coerceIn(0f, maxY.toFloat())
                val y0 = fy.toInt()
                val row0 = y0 * src.width
                val row1 = min(y0 + 1, maxY) * src.width
                val ty = fy - y0
                val outRow = y * newWidth
                for (x in 0 until newWidth) {
                    val tx = txs[x]
                    val top = mixPixel(p[row0 + xs0[x]], p[row0 + xs1[x]], tx)
                    val bottom = mixPixel(p[row1 + xs0[x]], p[row1 + xs1[x]], tx)
                    out[outRow + x] = mixPixel(top, bottom, ty)
                }
            }
        }
        return Image(newWidth, newHeight, out)
    }

    /** Shrinks the image so its long edge is at most [maxEdge], keeping the aspect ratio. */
    fun fit(src: Image, maxEdge: Int): Image {
        if (src.longEdge <= maxEdge) return src
        val scale = maxEdge.toFloat() / src.longEdge
        val w = max(1, (src.width * scale).roundToInt())
        val h = max(1, (src.height * scale).roundToInt())
        val factor = src.longEdge / maxEdge
        val pre = if (factor >= 2) downsample(src, factor) else src
        return resize(pre, w, h)
    }

    /** Box-average downsample by an integer factor. */
    fun downsample(src: Image, factor: Int): Image {
        if (factor <= 1) return src.copy()
        val w = (src.width + factor - 1) / factor
        val h = (src.height + factor - 1) / factor
        val out = IntArray(w * h)
        val p = src.pixels
        Parallel.rows(src.width * factor, h) { ya, yb -> for (y in ya until yb) {
            val ys = y * factor
            val ye = min(ys + factor, src.height)
            for (x in 0 until w) {
                val xs = x * factor
                val xe = min(xs + factor, src.width)
                var r = 0
                var g = 0
                var b = 0
                var n = 0
                for (yy in ys until ye) {
                    val row = yy * src.width
                    for (xx in xs until xe) {
                        val c = p[row + xx]
                        r += red(c); g += green(c); b += blue(c); n++
                    }
                }
                out[y * w + x] = rgb(r / n, g / n, b / n)
            }
        } }
        return Image(w, h, out)
    }

    /**
     * Fast approximate Gaussian blur. [radius] is in pixels of the source image
     * (roughly two standard deviations). Large radii are blurred at reduced size
     * and scaled back up, which keeps the cost almost constant.
     */
    fun blur(src: Image, radius: Float): Image {
        if (radius < 0.5f) return src.copy()
        val factor = max(1, floor(radius / 5f).toInt())
        val small = if (factor > 1) downsample(src, factor) else src.copy()
        val sigma = radius / 2f / factor
        val boxRadius = max(1, (sigma - 0.5f).roundToInt())
        boxBlur(small, boxRadius, passes = 3)
        return if (factor > 1) resize(small, src.width, src.height) else small
    }

    /** In-place separable box blur, repeated [passes] times. */
    fun boxBlur(img: Image, radius: Int, passes: Int = 3) {
        val tmp = IntArray(img.pixels.size)
        repeat(passes) {
            boxBlurH(img.pixels, tmp, img.width, img.height, radius)
            boxBlurV(tmp, img.pixels, img.width, img.height, radius)
        }
    }

    private fun boxBlurH(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        val div = 2 * r + 1
        // Rounding down on every pass would darken the picture.
        val half = r
        val last = w - 1
        Parallel.rows(w, h) { ya, yb -> for (y in ya until yb) {
            val row = y * w
            var sr = 0
            var sg = 0
            var sb = 0
            for (i in -r..r) {
                val c = src[row + clampInt(i, 0, last)]
                sr += red(c); sg += green(c); sb += blue(c)
            }
            for (x in 0 until w) {
                dst[row + x] = (0xFF shl 24) or (((sr + half) / div) shl 16) or (((sg + half) / div) shl 8) or ((sb + half) / div)
                val out = src[row + max(x - r, 0)]
                val inn = src[row + min(x + r + 1, last)]
                sr += red(inn) - red(out)
                sg += green(inn) - green(out)
                sb += blue(inn) - blue(out)
            }
        } }
    }

    /**
     * Vertical pass. Each worker takes a band of columns and walks down the rows,
     * keeping one running sum per column, so memory is read row by row.
     */
    private fun boxBlurV(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        val div = 2 * r + 1
        // Rounding down on every pass would darken the picture.
        val half = r
        val last = h - 1
        Parallel.ranges(w, h) { x0, x1 ->
            val n = x1 - x0
            val sr = IntArray(n)
            val sg = IntArray(n)
            val sb = IntArray(n)
            for (i in -r..r) {
                val row = clampInt(i, 0, last) * w
                for (k in 0 until n) {
                    val c = src[row + x0 + k]
                    sr[k] += red(c); sg[k] += green(c); sb[k] += blue(c)
                }
            }
            for (y in 0 until h) {
                val row = y * w + x0
                val outRow = max(y - r, 0) * w + x0
                val inRow = min(y + r + 1, last) * w + x0
                for (k in 0 until n) {
                    dst[row + k] = (0xFF shl 24) or (((sr[k] + half) / div) shl 16) or (((sg[k] + half) / div) shl 8) or
                        ((sb[k] + half) / div)
                    val out = src[outRow + k]
                    val inn = src[inRow + k]
                    sr[k] += red(inn) - red(out)
                    sg[k] += green(inn) - green(out)
                    sb[k] += blue(inn) - blue(out)
                }
            }
        }
    }

    /** Copies a rectangle out of the image. The rectangle is clamped to the image bounds. */
    fun crop(src: Image, left: Int, top: Int, width: Int, height: Int): Image {
        val out = IntArray(width * height)
        for (y in 0 until height) {
            System.arraycopy(src.pixels, (top + y) * src.width + left, out, y * width, width)
        }
        return Image(width, height, out)
    }

    /** Bilinear sample at a fractional position, clamped to the edges. */
    fun sample(src: Image, x: Float, y: Float): Int {
        val fx = x.coerceIn(0f, (src.width - 1).toFloat())
        val fy = y.coerceIn(0f, (src.height - 1).toFloat())
        val x0 = fx.toInt()
        val y0 = fy.toInt()
        val x1 = min(x0 + 1, src.width - 1)
        val y1 = min(y0 + 1, src.height - 1)
        val p = src.pixels
        val top = mixPixel(p[y0 * src.width + x0], p[y0 * src.width + x1], fx - x0)
        val bottom = mixPixel(p[y1 * src.width + x0], p[y1 * src.width + x1], fx - x0)
        return mixPixel(top, bottom, fy - y0)
    }
}
