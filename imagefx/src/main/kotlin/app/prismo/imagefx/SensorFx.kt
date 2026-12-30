package app.prismo.imagefx

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Cameras that see something other than ordinary light. Their colours are normal
 * [Look] grades; what makes them convincing is how the photo is read first.
 */
object SensorFx {

    /** Applies [look], reading the photo the way that look's camera would. */
    fun grade(src: Image, look: Look, strength: Float, personMask: Mask?): Image {
        if (look == Look.NONE || strength <= 0f) return src
        val read = when (look) {
            Look.NIGHT_VISION -> amplify(src)
            Look.THERMAL -> heatMap(src, personMask)
            else -> return Effects.grade(src, look, strength)
        }
        val graded = Effects.grade(read, look, 1f)
        if (strength >= 1f) return graded
        return Image(src.width, src.height, Parallel.pixels(src.width, src.height) { i ->
            mixPixel(src.pixels[i], graded.pixels[i], strength)
        })
    }

    /** An image intensifier: turns the gain up until even a dark photo is readable. */
    private fun amplify(src: Image): Image {
        // The gamma that brings the middle brightness to a fixed level; bright photos are left alone.
        val median = percentiles(src, 0.5f)[0].coerceIn(0.02f, 0.98f)
        val gamma = (kotlin.math.ln(0.42f) / kotlin.math.ln(median)).coerceIn(0.35f, 1.2f)
        val curve = IntArray(256) { ((it / 255f).pow(gamma) * 255f).roundToInt() }
        return Image(src.width, src.height, Parallel.pixels(src.width, src.height) { i ->
            val l = curve[grey(src.pixels[i])]
            rgb(l, l, l)
        })
    }

    /**
     * A guess at temperature as a grey image, white being hottest. A photo holds no
     * heat, so people are taken to be the warmest thing in it, then warm colours,
     * then light. Without a person, colour and light decide alone.
     */
    private fun heatMap(src: Image, personMask: Mask?): Image {
        val w = src.width
        val h = src.height
        val person = personMask?.let { MaskRefine.refine(src, it) }
        val (low, high) = percentiles(src, 0.02f, 0.98f)
        val range = max(0.15f, high - low)
        val heat = Image(w, h, Parallel.pixels(w, h) { i ->
            val p = src.pixels[i]
            val light = clamp01((grey(p) / 255f - low) / range)
            val warmth = (red(p) - blue(p)) / 255f
            val scene = clamp01(0.08f + 0.5f * light + 0.45f * warmth)
            val t = if (person == null) {
                clamp01(0.03f + 0.75f * light + 0.5f * warmth)
            } else {
                val body = clamp01(0.58f + 0.3f * light + 0.35f * warmth)
                lerp(scene * 0.7f, body, person[i])
            }
            val v = (t * 255f).roundToInt()
            rgb(v, v, v)
        })
        // Thermal sensors are coarse: soft contours, no fine texture.
        return Ops.blur(heat, src.longEdge * 0.004f)
    }

    /** The view through a night-vision monocular: a round, soft-edged window in black. */
    internal fun goggles(src: Image): Image {
        val w = src.width
        val h = src.height
        // Longer photos get a slightly squared oval, which keeps more of the picture than a circle.
        val radius = min(w, h) * 0.5f
        val rx = lerp(radius, w * 0.5f, 0.85f) * 0.98f
        val ry = lerp(radius, h * 0.5f, 0.85f) * 0.98f
        return Image(w, h, Parallel.pixels(w, h) { i ->
            val dx = (i % w + 0.5f - w / 2f) / rx
            val dy = (i / w + 0.5f - h / 2f) / ry
            val d = sqrt(sqrt(dx * dx * dx * dx + dy * dy * dy * dy + dx * dx * dy * dy))
            val light = (1f - 0.55f * smoothstep(0.6f, 0.97f, d)) * (1f - smoothstep(0.96f, 1f, d))
            mixPixel(rgb(0, 0, 0), src.pixels[i], light)
        })
    }

    private fun grey(p: Int): Int = (54 * red(p) + 183 * green(p) + 19 * blue(p)) shr 8

    /** Brightness (0..1) below which each share of the photo lies. */
    internal fun percentiles(img: Image, vararg shares: Float): FloatArray {
        val counts = IntArray(256)
        for (p in img.pixels) counts[grey(p)]++
        return FloatArray(shares.size) { k ->
            val target = shares[k] * img.pixels.size
            var seen = 0
            var v = 0
            while (v < 255 && seen + counts[v] < target) seen += counts[v++]
            v / 255f
        }
    }
}
