package app.prismo.imagefx

import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

/** Basic photo corrections. Every slider is -1..1 with 0 as neutral, except [EditSettings.sharpen] and [EditSettings.fade] (0..1). */
object Adjust {

    fun apply(src: Image, s: EditSettings): Image = sharpen(clarity(tone(src, s), s.clarity), s.sharpen)

    /** Exposure, contrast, white balance, highlights, shadows, saturation and fade, in one pass. */
    private fun tone(src: Image, s: EditSettings): Image {
        val curves = s.exposure != 0f || s.contrast != 0f || s.warmth != 0f || s.tint != 0f
        val light = s.highlights != 0f || s.shadows != 0f
        if (!curves && !light && s.saturation == 0f && s.fade <= 0f) return src

        val r = curve(s, gain = 1f + s.warmth * 0.18f + s.tint * 0.05f)
        val g = curve(s, gain = 1f - s.tint * 0.12f)
        val b = curve(s, gain = 1f - s.warmth * 0.22f + s.tint * 0.05f)
        val lift = FloatArray(256) { lightGain(it / 255f, s.highlights, s.shadows) }
        val sat = if (s.saturation >= 0f) 1f + s.saturation * 0.9f else 1f + s.saturation
        val fade = clamp01(s.fade)
        val out = Parallel.pixels(src.width, src.height) { i ->
            val p = src.pixels[i]
            var pr = r[red(p)]
            var pg = g[green(p)]
            var pb = b[blue(p)]
            if (light) {
                val k = lift[clamp255((luma(pr, pg, pb) * 255f).roundToInt())]
                pr *= k; pg *= k; pb *= k
            }
            if (sat != 1f) {
                val l = luma(pr, pg, pb)
                pr = l + (pr - l) * sat
                pg = l + (pg - l) * sat
                pb = l + (pb - l) * sat
            }
            if (fade > 0f) {
                // Lifted blacks and softened whites, like an old print.
                pr = lerp(pr, 0.14f + pr * 0.76f, fade)
                pg = lerp(pg, 0.14f + pg * 0.76f, fade)
                pb = lerp(pb, 0.14f + pb * 0.76f, fade)
            }
            rgb((pr * 255f).roundToInt(), (pg * 255f).roundToInt(), (pb * 255f).roundToInt())
        }
        return Image(src.width, src.height, out)
    }

    private fun curve(s: EditSettings, gain: Float): FloatArray = FloatArray(256) { i ->
        var v = clamp01(i / 255f * gain)
        // Brightening bends toward white instead of clipping, so skies keep some detail.
        val stops = 2f.pow(s.exposure * 1.2f)
        v = if (stops >= 1f) 1f - (1f - v).pow(stops) else v * stops
        v = if (s.contrast >= 0f) lerp(v, v * v * (3f - 2f * v), s.contrast) else lerp(v, 0.5f, -s.contrast * 0.6f)
        clamp01(v)
    }

    /** How much to scale a pixel of brightness [l]. Black and white stay where they are. */
    private fun lightGain(l: Float, highlights: Float, shadows: Float): Float {
        if (l <= 0f) return 1f
        val dark = 1f - l
        val shadowWeight = l * dark * dark * dark
        val highlightWeight = dark * l * l * l
        return clamp01(l + (shadows * shadowWeight + highlights * highlightWeight) * 0.95f) / l
    }

    /** Local contrast. Negative values soften instead. */
    private fun clarity(src: Image, amount: Float): Image =
        if (amount == 0f) src else unsharp(src, src.longEdge * 0.025f, amount * 0.6f, protectEnds = true)

    private fun sharpen(src: Image, amount: Float): Image =
        if (amount <= 0f) src else unsharp(src, max(1.2f, src.longEdge * 0.0012f), amount * 1.3f, protectEnds = false)

    private fun unsharp(src: Image, radius: Float, amount: Float, protectEnds: Boolean): Image {
        val soft = Ops.blur(src, radius)
        val out = Parallel.pixels(src.width, src.height) { i ->
            val p = src.pixels[i]
            val q = soft.pixels[i]
            val l = luma(red(p) / 255f, green(p) / 255f, blue(p) / 255f)
            val detail = l - luma(red(q) / 255f, green(q) / 255f, blue(q) / 255f)
            val weight = if (protectEnds) 4f * l * (1f - l) else 1f
            val d = (detail * amount * weight * 255f).roundToInt()
            rgb(red(p) + d, green(p) + d, blue(p) + d)
        }
        return Image(src.width, src.height, out)
    }
}
