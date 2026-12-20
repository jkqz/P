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
        for (y in 0 until newHeight) {
            val fy = ((y + 0.5f) * sy - 0.5f).coerceIn(0f, maxY.toFloat())
            val y0 = fy.toInt()
            val y1 = min(y0 + 1, maxY)
            val ty = fy - y0
            for (x in 0 until newWidth) {
                val fx = ((x + 0.5f) * sx - 0.5f).coerceIn(0f, maxX.toFloat())
                val x0 = fx.toInt()
                val x1 = min(x0 + 1, maxX)
                val tx = fx - x0
                val top = mixPixel(p[y0 * src.width + x0], p[y0 * src.width + x1], tx)
                val bottom = mixPixel(p[y1 * src.width + x0], p[y1 * src.width + x1], tx)
                out[y * newWidth + x] = mixPixel(top, bottom, ty)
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
        for (y in 0 until h) {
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
        }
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
        val last = w - 1
        for (y in 0 until h) {
            val row = y * w
            var sr = 0
            var sg = 0
            var sb = 0
            for (i in -r..r) {
                val c = src[row + clampInt(i, 0, last)]
                sr += red(c); sg += green(c); sb += blue(c)
            }
            for (x in 0 until w) {
                dst[row + x] = (0xFF shl 24) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
                val out = src[row + max(x - r, 0)]
                val inn = src[row + min(x + r + 1, last)]
                sr += red(inn) - red(out)
                sg += green(inn) - green(out)
                sb += blue(inn) - blue(out)
            }
        }
    }

    private fun boxBlurV(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        val div = 2 * r + 1
        val last = h - 1
        for (x in 0 until w) {
            var sr = 0
            var sg = 0
            var sb = 0
            for (i in -r..r) {
                val c = src[clampInt(i, 0, last) * w + x]
                sr += red(c); sg += green(c); sb += blue(c)
            }
            for (y in 0 until h) {
                dst[y * w + x] = (0xFF shl 24) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
                val out = src[max(y - r, 0) * w + x]
                val inn = src[min(y + r + 1, last) * w + x]
                sr += red(inn) - red(out)
                sg += green(inn) - green(out)
                sb += blue(inn) - blue(out)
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

    /** Resizes a mask to the given size with bilinear filtering and blurs its edge by [feather] pixels. */
    fun prepareMask(mask: Mask, width: Int, height: Int, feather: Float): FloatArray {
        // Reuse the image path: store the weight in the grey channels.
        val asImage = Image(mask.width, mask.height, IntArray(mask.values.size) { i ->
            val v = (clamp01(mask.values[i]) * 255f).roundToInt()
            rgb(v, v, v)
        })
        val scaledFeather = feather * mask.width / width
        val blurred = if (scaledFeather >= 0.5f) blur(asImage, scaledFeather) else asImage
        val resized = resize(blurred, width, height)
        return FloatArray(width * height) { i -> green(resized.pixels[i]) / 255f }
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
