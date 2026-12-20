package app.prismo.imagefx

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Snaps a coarse person mask to the edges in the photo.
 *
 * Segmentation models give a soft, low-detail outline: hair, ears and fingers
 * come out as a blurry band, so a background blur either eats them or leaves a
 * sharp ring of background around them. Inside that uncertain band this builds
 * a local colour model (the average person colour and the average background
 * colour nearby, weighted by the coarse mask) and asks of each pixel which of
 * the two it looks like, the way simple matting works. The averages are
 * computed small and applied at full resolution, so single hair strands count.
 */
object MaskRefine {

    /** Long edge the local colour averages are computed at. */
    private const val WORK_EDGE = 512

    /**
     * Returns the refined mask at the size of [image], values 0..1.
     * [radius] is the neighbourhood the colours are averaged over, as a fraction of the long edge.
     */
    fun refine(image: Image, mask: Mask, radius: Float = 0.04f): FloatArray {
        val small = Ops.fit(image, WORK_EDGE)
        val w = small.width
        val h = small.height
        val n = w * h
        val r = max(1, (radius * max(w, h)).roundToInt())

        val p = resample(mask, w, h)
        val q = FloatArray(n) { 1f - p[it] }
        fun channel(shift: Int, weight: FloatArray) =
            boxMean(FloatArray(n) { ((small.pixels[it] shr shift) and 0xFF) / 255f * weight[it] }, w, h, r)
        val fw = boxMean(p, w, h, r)
        val bw = boxMean(q, w, h, r)
        val fr = channel(16, p)
        val fg = channel(8, p)
        val fb = channel(0, p)
        val br = channel(16, q)
        val bg = channel(8, q)
        val bb = channel(0, q)
        // Per small pixel: mean person colour, mean background colour (0..1), or NaN where one side is absent.
        for (i in 0 until n) {
            if (fw[i] < 0.02f || bw[i] < 0.02f) {
                fr[i] = Float.NaN
                continue
            }
            fr[i] /= fw[i]; fg[i] /= fw[i]; fb[i] /= fw[i]
            br[i] /= bw[i]; bg[i] /= bw[i]; bb[i] /= bw[i]
        }

        val outW = image.width
        val outH = image.height
        val coarse = resample(mask, outW, outH)
        val sx = w.toFloat() / outW
        val sy = h.toFloat() / outH
        Parallel.rows(outW, outH) { ya, yb ->
            for (y in ya until yb) {
                val sy0 = clampInt(((y + 0.5f) * sy).toInt(), 0, h - 1)
                for (x in 0 until outW) {
                    val i = y * outW + x
                    val c = coarse[i]
                    // Only the uncertain band is re-decided; confident areas are trusted as they are.
                    val band = smoothstep(0.02f, 0.15f, c) * (1f - smoothstep(0.85f, 0.98f, c))
                    if (band <= 0f) continue
                    val k = sy0 * w + clampInt(((x + 0.5f) * sx).toInt(), 0, w - 1)
                    if (fr[k].isNaN()) continue
                    val px = image.pixels[i]
                    val ir = red(px) / 255f - br[k]
                    val ig = green(px) / 255f - bg[k]
                    val ib = blue(px) / 255f - bb[k]
                    val dr = fr[k] - br[k]
                    val dg = fg[k] - bg[k]
                    val db = fb[k] - bb[k]
                    val dist2 = dr * dr + dg * dg + db * db
                    // Person and background colours too alike to tell apart: keep the model's guess.
                    val trust = smoothstep(0.004f, 0.04f, dist2)
                    if (trust <= 0f) continue
                    val alpha = clamp01((ir * dr + ig * dg + ib * db) / dist2)
                    coarse[i] = lerp(c, alpha, band * trust)
                }
            }
        }
        return coarse
    }

    /** Bilinear resample of a mask to w x h. */
    internal fun resample(mask: Mask, w: Int, h: Int): FloatArray {
        val out = FloatArray(w * h)
        val sx = mask.width.toFloat() / w
        val sy = mask.height.toFloat() / h
        // Shrinking a lot: average first so thin parts of the mask are not skipped.
        val src = if (sx >= 2f && sy >= 2f) boxShrink(mask, min(sx, sy).toInt()) else mask
        val ssx = src.width.toFloat() / w
        val ssy = src.height.toFloat() / h
        Parallel.rows(w, h) { ya, yb -> for (y in ya until yb) {
            val fy = ((y + 0.5f) * ssy - 0.5f).coerceIn(0f, (src.height - 1).toFloat())
            val y0 = fy.toInt()
            val y1 = min(y0 + 1, src.height - 1)
            for (x in 0 until w) {
                val fx = ((x + 0.5f) * ssx - 0.5f).coerceIn(0f, (src.width - 1).toFloat())
                val x0 = fx.toInt()
                val x1 = min(x0 + 1, src.width - 1)
                val v = src.values
                out[y * w + x] = clamp01(
                    lerp(
                        lerp(v[y0 * src.width + x0], v[y0 * src.width + x1], fx - x0),
                        lerp(v[y1 * src.width + x0], v[y1 * src.width + x1], fx - x0),
                        fy - y0,
                    ),
                )
            }
        } }
        return out
    }

    private fun boxShrink(mask: Mask, factor: Int): Mask {
        val w = (mask.width + factor - 1) / factor
        val h = (mask.height + factor - 1) / factor
        val out = FloatArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var sum = 0f
            var n = 0
            for (yy in y * factor until min((y + 1) * factor, mask.height)) {
                for (xx in x * factor until min((x + 1) * factor, mask.width)) {
                    sum += mask.values[yy * mask.width + xx]
                    n++
                }
            }
            out[y * w + x] = sum / n
        }
        return Mask(w, h, out)
    }

    /** Mean over a (2r+1)² window with edge clamping, via running sums. */
    internal fun boxMean(src: FloatArray, w: Int, h: Int, r: Int): FloatArray {
        val tmp = FloatArray(w * h)
        val out = FloatArray(w * h)
        val div = 1f / (2 * r + 1)
        Parallel.rows(w, h) { y0, y1 ->
            for (y in y0 until y1) {
                val row = y * w
                var s = 0f
                for (i in -r..r) s += src[row + clampInt(i, 0, w - 1)]
                for (x in 0 until w) {
                    tmp[row + x] = s * div
                    s += src[row + min(x + r + 1, w - 1)] - src[row + max(x - r, 0)]
                }
            }
        }
        Parallel.ranges(w, h) { x0, x1 ->
            val sums = FloatArray(x1 - x0)
            for (i in -r..r) {
                val row = clampInt(i, 0, h - 1) * w
                for (k in sums.indices) sums[k] += tmp[row + x0 + k]
            }
            for (y in 0 until h) {
                val row = y * w + x0
                val inRow = min(y + r + 1, h - 1) * w + x0
                val outRow = max(y - r, 0) * w + x0
                for (k in sums.indices) {
                    out[row + k] = sums[k] * div
                    sums[k] += tmp[inRow + k] - tmp[outRow + k]
                }
            }
        }
        return out
    }
}
