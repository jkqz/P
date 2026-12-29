package app.prismo.imagefx

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Background blurs that behave like light in a real camera.
 *
 * - Colours are averaged in linear light, and near-white pixels count for more, since a
 *   photo clips lamps and the sky far below their true brightness. Lights then open up
 *   into bright discs and trails instead of fading to grey.
 * - Each pixel can carry a weight. Pixels of the person get 0, so their colour never
 *   bleeds into the background behind them.
 * - Everything is kept in floats until the end and then dithered, so a smooth sky does
 *   not break up into bands.
 *
 * Large blurs run at reduced size, which keeps the cost about the same at any strength.
 */
internal object LensFx {

    /** Round blur of [radius] pixels, like an out-of-focus lens. [weight] is 0..1 per pixel; null counts all. */
    fun disc(src: Image, radius: Float, weight: FloatArray? = null): Image {
        if (radius < 0.5f) return src.copy()
        val factor = max(1, ceil(radius / MAX_DISC).toInt())
        val r = radius / factor
        val w = (src.width + factor - 1) / factor
        val h = (src.height + factor - 1) / factor
        val reach = ceil(r).toInt()
        val pad = reach + 2
        val size = 2 * reach + 1
        // How far the disc extends sideways on each of its rows.
        val halfWidths = FloatArray(size) { i -> sqrt(max(0f, r * r - (i - reach) * (i - reach))) + 0.5f }
        val rowShare = DoubleArray(size) { i -> clamp01(r + 0.5f - abs(i - reach)).toDouble() }
        val target = Target(src, factor, w, h)
        Parallel.rows(w * size, h) { y0, y1 ->
            // Running sums along the rows under the disc, so a row of it costs two lookups.
            val stride = w + 2 * pad + 1
            val sums = Array(size) { DoubleArray(stride * 4) }
            val held = IntArray(size) { Int.MIN_VALUE }
            val row = FloatArray(w * 4)
            val acc = DoubleArray(w * 4)
            for (y in y0 until y1) {
                acc.fill(0.0)
                for (i in 0 until size) {
                    val sy = clampInt(y + i - reach, 0, h - 1)
                    val slot = sy % size
                    val s = sums[slot]
                    if (held[slot] != sy) {
                        readRow(src, weight, factor, sy, w, row)
                        sumRow(row, w, pad, s)
                        held[slot] = sy
                    }
                    // Fractional ends, so the blur grows smoothly with its slider.
                    val hw = halfWidths[i]
                    val share = rowShare[i]
                    val whole = floor(hw).toInt()
                    val part = (hw - whole).toDouble()
                    val rest = 1.0 - part
                    // The span is centred on the pixel's middle, half a cell into the running sum.
                    val a = (pad - whole) * 4
                    val b = (pad + whole) * 4
                    for (k in 0 until w * 4) {
                        val hi = (s[b + k] + s[b + k + 4]) * 0.5 * rest + (s[b + k + 4] + s[b + k + 8]) * 0.5 * part
                        val lo = (s[a + k] + s[a + k + 4]) * 0.5 * rest + (s[a + k - 4] + s[a + k]) * 0.5 * part
                        acc[k] += (hi - lo) * share
                    }
                }
                for (x in 0 until w) target.set(x, y, acc[x * 4], acc[x * 4 + 1], acc[x * 4 + 2], acc[x * 4 + 3])
            }
        }
        return target.toImage()
    }

    /** Streaks of [length] pixels along [angle] (0..1 = 0..180 degrees), like panning the camera. */
    fun motion(src: Image, length: Float, angle: Float, weight: FloatArray? = null): Image {
        if (length < 1f) return src.copy()
        val factor = max(planeFactor(src), ceil(length / MAX_STREAK).toInt())
        val w = (src.width + factor - 1) / factor
        val h = (src.height + factor - 1) / factor
        val plane = readPlane(src, weight, factor, w, h)
        val rad = angle * PI.toFloat()
        val dx = cos(rad)
        val dy = sin(rad)
        // Step one pixel at a time along the main axis; the other axis is interpolated.
        val alongX = abs(dx) >= abs(dy)
        val major = if (alongX) dx else dy
        val slope = (if (alongX) dy else dx) / major
        val half = length / factor * abs(major) / 2f
        val steps = ceil(half).toInt()
        val target = Target(src, factor, w, h)
        Parallel.rows(w * (2 * steps + 1), h) { y0, y1 ->
            val acc = FloatArray(w * 4)
            for (y in y0 until y1) {
                acc.fill(0f)
                for (k in -steps..steps) {
                    // The outermost samples fade in, so the streak grows smoothly with its slider.
                    val end = min(1f, half + 0.5f - (abs(k) - 0.5f))
                    if (end <= 0f) continue
                    val side = slope * k
                    val near = floor(side).toInt()
                    val t = side - near
                    for (n in 0..1) {
                        val share = end * if (n == 0) 1f - t else t
                        if (share <= 0f) continue
                        val ox = if (alongX) k else near + n
                        val oy = if (alongX) near + n else k
                        val row = clampInt(y + oy, 0, h - 1) * w
                        for (x in 0 until w) {
                            val p = (row + clampInt(x + ox, 0, w - 1)) * 4
                            val q = x * 4
                            acc[q] += plane[p] * share
                            acc[q + 1] += plane[p + 1] * share
                            acc[q + 2] += plane[p + 2] * share
                            acc[q + 3] += plane[p + 3] * share
                        }
                    }
                }
                for (x in 0 until w) target.set(x, y, acc[x * 4], acc[x * 4 + 1], acc[x * 4 + 2], acc[x * 4 + 3])
            }
        }
        return target.toImage()
    }

    /** Streaks running toward a centre point (normalized), like zooming during the exposure. */
    fun zoom(src: Image, strength: Float, centerX: Float, centerY: Float, weight: FloatArray? = null): Image {
        if (strength <= 0f) return src.copy()
        val cxFull = centerX * src.width
        val cyFull = centerY * src.height
        val farX = max(cxFull, src.width - cxFull)
        val farY = max(cyFull, src.height - cyFull)
        val longest = strength * sqrt(farX * farX + farY * farY)
        val factor = max(planeFactor(src), ceil(longest / MAX_STREAK).toInt())
        val w = (src.width + factor - 1) / factor
        val h = (src.height + factor - 1) / factor
        val plane = readPlane(src, weight, factor, w, h)
        val cx = cxFull / factor - 0.5f
        val cy = cyFull / factor - 0.5f
        val target = Target(src, factor, w, h)
        Parallel.rows(w * 16, h) { y0, y1 ->
            for (y in y0 until y1) for (x in 0 until w) {
                val dx = (x - cx) * strength
                val dy = (y - cy) * strength
                // At least one sample per pixel travelled, or the streak falls apart into copies.
                val steps = max(1, ceil(sqrt(dx * dx + dy * dy)).toInt())
                var r = 0f
                var g = 0f
                var b = 0f
                var a = 0f
                for (k in 0..steps) {
                    val t = k.toFloat() / steps
                    val sx = clampInt((x - dx * t).roundToInt(), 0, w - 1)
                    val sy = clampInt((y - dy * t).roundToInt(), 0, h - 1)
                    val p = (sy * w + sx) * 4
                    r += plane[p]; g += plane[p + 1]; b += plane[p + 2]; a += plane[p + 3]
                }
                target.set(x, y, r, g, b, a)
            }
        }
        val out = target.toImage()
        // Around the centre nothing moves, so show the photo itself there, not its reduced copy.
        Parallel.rows(src.width, src.height) { y0, y1 ->
            for (y in y0 until y1) {
                val dy = (y - cyFull) * strength
                for (x in 0 until src.width) {
                    val dx = (x - cxFull) * strength
                    val moved = sqrt(dx * dx + dy * dy)
                    if (moved >= 2f * factor) continue
                    val i = y * src.width + x
                    out.pixels[i] = mixPixel(src.pixels[i], out.pixels[i], smoothstep(0.5f * factor, 2f * factor, moved))
                }
            }
        }
        return out
    }

    // ---- Linear light -------------------------------------------------------

    private val toLinear = FloatArray(256) { i ->
        val v = i / 255f
        if (v <= 0.04045f) v / 12.92f else ((v + 0.055f) / 1.055f).pow(2.4f)
    }

    private val fromLinear = FloatArray(4097) { i ->
        // Indexed by the square root, which spreads the dark tones over enough entries.
        val v = (i / 4096f) * (i / 4096f)
        255f * if (v <= 0.0031308f) v * 12.92f else 1.055f * v.pow(1 / 2.4f) - 0.055f
    }

    private fun encode(linear: Float): Float = fromLinear[(sqrt(clamp01(linear)) * 4096f + 0.5f).toInt()]

    /** How much a pixel counts, by its brightest channel: ordinary tones 1, blown-out lights more. */
    private val lightWeight = FloatArray(256) { i -> 1f + HIGHLIGHT_GAIN * smoothstep(0.86f, 1f, i / 255f) }

    /**
     * Row [y] of the photo shrunk by [factor]: red, green and blue in linear light, each
     * multiplied by the pixel's weight, then that weight.
     */
    private fun readRow(src: Image, weight: FloatArray?, factor: Int, y: Int, w: Int, out: FloatArray, at: Int = 0) {
        out.fill(0f, at, at + w * 4)
        val ys = y * factor
        val ye = min(ys + factor, src.height)
        for (yy in ys until ye) {
            val row = yy * src.width
            for (x in 0 until w) {
                val q = at + x * 4
                for (xx in x * factor until min((x + 1) * factor, src.width)) {
                    val i = row + xx
                    val k = weight?.get(i) ?: 1f
                    if (k <= 0f) continue
                    val p = src.pixels[i]
                    val r = red(p)
                    val g = green(p)
                    val b = blue(p)
                    val a = k * lightWeight[max(r, max(g, b))]
                    out[q] += toLinear[r] * a
                    out[q + 1] += toLinear[g] * a
                    out[q + 2] += toLinear[b] * a
                    out[q + 3] += a
                }
            }
        }
    }

    private fun readPlane(src: Image, weight: FloatArray?, factor: Int, w: Int, h: Int): FloatArray {
        val out = FloatArray(w * h * 4)
        Parallel.rows(src.width * factor, h) { y0, y1 ->
            for (y in y0 until y1) readRow(src, weight, factor, y, w, out, y * w * 4)
        }
        return out
    }

    /** Running sum of [row] with its end pixels repeated [pad] times: entry k sums the first k cells. */
    private fun sumRow(row: FloatArray, w: Int, pad: Int, out: DoubleArray) {
        for (c in 0..3) out[c] = 0.0
        for (x in 0 until w + 2 * pad) {
            val p = clampInt(x - pad, 0, w - 1) * 4
            val q = x * 4
            for (c in 0..3) out[q + 4 + c] = out[q + c] + row[p + c]
        }
    }

    /** Collects blurred pixels at reduced size and turns them into a photo-sized image. */
    private class Target(val src: Image, val factor: Int, val w: Int, val h: Int) {
        private val direct = if (factor == 1) IntArray(w * h) else null
        private val small = if (factor == 1) null else FloatArray(w * h * 3)

        fun set(x: Int, y: Int, r: Double, g: Double, b: Double, a: Double) {
            val k = if (a > MIN_WEIGHT) 1.0 / a else 0.0
            set(x, y, (r * k).toFloat(), (g * k).toFloat(), (b * k).toFloat(), if (k > 0.0) 1f else 0f)
        }

        /** Colour sums and their total weight. Without any weight nearby, the photo shows through. */
        fun set(x: Int, y: Int, r: Float, g: Float, b: Float, a: Float) {
            val er: Float
            val eg: Float
            val eb: Float
            if (a > MIN_WEIGHT) {
                er = encode(r / a)
                eg = encode(g / a)
                eb = encode(b / a)
            } else {
                val p = src[min(x * factor, src.width - 1), min(y * factor, src.height - 1)]
                er = red(p).toFloat()
                eg = green(p).toFloat()
                eb = blue(p).toFloat()
            }
            if (direct != null) {
                direct[y * w + x] = dithered(er, eg, eb, x, y)
            } else {
                val q = (y * w + x) * 3
                small!![q] = er
                small[q + 1] = eg
                small[q + 2] = eb
            }
        }

        fun toImage(): Image {
            if (direct != null) return Image(w, h, direct)
            val s = small!!
            val out = IntArray(src.width * src.height)
            Parallel.rows(src.width, src.height) { y0, y1 ->
                for (y in y0 until y1) {
                    val fy = ((y + 0.5f) / factor - 0.5f).coerceIn(0f, (h - 1).toFloat())
                    val ya = fy.toInt()
                    val ty = fy - ya
                    val rowA = ya * w
                    val rowB = min(ya + 1, h - 1) * w
                    for (x in 0 until src.width) {
                        val fx = ((x + 0.5f) / factor - 0.5f).coerceIn(0f, (w - 1).toFloat())
                        val xa = fx.toInt()
                        val tx = fx - xa
                        val xb = min(xa + 1, w - 1)
                        val aa = (rowA + xa) * 3
                        val ab = (rowA + xb) * 3
                        val ba = (rowB + xa) * 3
                        val bb = (rowB + xb) * 3
                        out[y * src.width + x] = dithered(
                            lerp(lerp(s[aa], s[ab], tx), lerp(s[ba], s[bb], tx), ty),
                            lerp(lerp(s[aa + 1], s[ab + 1], tx), lerp(s[ba + 1], s[bb + 1], tx), ty),
                            lerp(lerp(s[aa + 2], s[ab + 2], tx), lerp(s[ba + 2], s[bb + 2], tx), ty),
                            x, y,
                        )
                    }
                }
            }
            return Image(src.width, src.height, out)
        }
    }

    /** Rounds up or down by chance, in proportion to the fraction, so gradients stay smooth. */
    private fun dithered(r: Float, g: Float, b: Float, x: Int, y: Int): Int {
        val d = 0.02f + 0.96f * hash01(x, y, 5)
        return rgb((r + d).toInt(), (g + d).toInt(), (b + d).toInt())
    }

    /** Reduced size at which a whole plane of floats still fits in a phone's memory. */
    private fun planeFactor(src: Image): Int = if (src.pixels.size > 4_000_000) 2 else 1

    /** Largest disc radius and streak length, in pixels at reduced size. */
    private const val MAX_DISC = 12f
    private const val MAX_STREAK = 40f

    private const val HIGHLIGHT_GAIN = 3f
    private const val MIN_WEIGHT = 1e-3f
}
