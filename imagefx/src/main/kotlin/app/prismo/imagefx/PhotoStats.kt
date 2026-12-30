package app.prismo.imagefx

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * What a photo looks like in numbers, for [SmartEdit]. Brightness and shares are 0..1.
 * Measured on a small copy, so it takes a few milliseconds.
 */
data class PhotoStats(
    /** Brightness that 2%, 50% and 98% of the photo stay below. */
    val black: Float,
    val middle: Float,
    val white: Float,
    /** Share of nearly black and of blown-out pixels. */
    val dark: Float,
    val blown: Float,
    /** Average colourfulness, 0 for black and white. */
    val colour: Float,
    /** Red minus blue, and green minus the other two, of what is probably grey or white in reality. */
    val castWarm: Float,
    val castGreen: Float,
    /** Shares of the photo by the colour of things. */
    val foliage: Float,
    val blueSky: Float,
    /** Orange and yellow glow in the brighter parts. */
    val warmGlow: Float,
    /** Bright and colourless, like snow, cloud or a white wall. */
    val pale: Float,
    /** Vivid pink, violet, blue and cyan that is bright against its surroundings. */
    val neon: Float,
    /** How much of the photo the people fill. */
    val people: Float,
    val faces: Int,
    /** Width of the largest face. */
    val faceSize: Float,
    /** Average brightness of the faces, or null without any. */
    val faceBrightness: Float?,
    /** Fine detail in what is not a person: high for a busy background. */
    val busyBackground: Float,
) {
    val contrast: Float get() = white - black
    val monochrome: Boolean get() = colour < 0.035f

    /** 1 for a night scene, 0 in daylight. Large blown-out areas in the dark are windows by day, not lamps. */
    val night: Float
        get() = smoothstep(0.42f, 0.65f, dark) * (1f - smoothstep(0.12f, 0.22f, middle)) * (1f - smoothstep(0.04f, 0.09f, blown))

    companion object {
        private const val EDGE = 256

        fun measure(photo: Image, analysis: Analysis = Analysis()): PhotoStats {
            val img = Ops.fit(photo, EDGE)
            val w = img.width
            val h = img.height
            val n = w * h
            val light = FloatArray(n)
            val histogram = IntArray(256)
            var dark = 0
            var blown = 0
            var foliage = 0
            var sky = 0
            var glow = 0
            var pale = 0
            var neon = 0
            var colour = 0.0
            var greyWarm = 0.0
            var greyGreen = 0.0
            var greys = 0
            for (i in 0 until n) {
                val p = img.pixels[i]
                val r = red(p) / 255f
                val g = green(p) / 255f
                val b = blue(p) / 255f
                val l = luma(r, g, b)
                light[i] = l
                histogram[(l * 255f).toInt()]++
                val hi = max(r, max(g, b))
                val chroma = hi - min(r, min(g, b))
                val saturation = if (hi > 0f) chroma / hi else 0f
                colour += chroma
                if (l < 0.14f) dark++
                if (l > 0.97f) blown++
                if (l > 0.2f && l < 0.95f && saturation < 0.22f) {
                    greyWarm += r - b
                    greyGreen += g - (r + b) / 2f
                    greys++
                }
                if (l > 0.72f && saturation < 0.15f) pale++
                if (chroma > 0.08f && saturation > 0.2f) {
                    val hue = hue(r, g, b, hi, chroma)
                    when {
                        hue in 65f..165f -> foliage++
                        hue in 190f..250f && l > 0.3f && i < n * 6 / 10 -> sky++
                        hue in 12f..55f && l > 0.35f && saturation > 0.28f -> glow++
                    }
                    if (hue in 175f..345f && saturation > 0.55f && hi > 0.55f) neon++
                }
            }

            fun share(count: Int) = count.toFloat() / n
            val mask = analysis.personMask
            fun person(x: Int, y: Int): Boolean = mask != null &&
                mask.values[(y * mask.height / h) * mask.width + x * mask.width / w] > 0.5f

            var people = 0
            var detail = 0.0
            var background = 0
            for (y in 0 until h - 1) for (x in 0 until w - 1) {
                if (person(x, y)) {
                    people++
                    continue
                }
                val i = y * w + x
                detail += abs(light[i] - light[i + 1]) + abs(light[i] - light[i + w])
                background++
            }

            var faceLight = 0.0
            var facePixels = 0
            for (face in analysis.faces) {
                // The middle of the box, to leave out hair and background.
                val x0 = ((face.left + face.width * 0.2f) * w).toInt().coerceIn(0, w - 1)
                val x1 = ((face.right - face.width * 0.2f) * w).toInt().coerceIn(x0, w - 1)
                val y0 = ((face.top + face.height * 0.2f) * h).toInt().coerceIn(0, h - 1)
                val y1 = ((face.bottom - face.height * 0.2f) * h).toInt().coerceIn(y0, h - 1)
                for (y in y0..y1) for (x in x0..x1) {
                    faceLight += light[y * w + x]
                    facePixels++
                }
            }

            return PhotoStats(
                black = percentile(histogram, n, 0.02f),
                middle = percentile(histogram, n, 0.5f),
                white = percentile(histogram, n, 0.98f),
                dark = share(dark),
                blown = share(blown),
                colour = (colour / n).toFloat(),
                // A handful of grey pixels says nothing about the light.
                castWarm = if (greys > n / 20) (greyWarm / greys).toFloat() else 0f,
                castGreen = if (greys > n / 20) (greyGreen / greys).toFloat() else 0f,
                foliage = share(foliage),
                blueSky = share(sky),
                warmGlow = share(glow),
                pale = share(pale),
                neon = share(neon),
                people = share(people),
                faces = analysis.faces.size,
                faceSize = analysis.faces.maxOfOrNull { it.width } ?: 0f,
                faceBrightness = if (facePixels > 0) (faceLight / facePixels).toFloat() else null,
                busyBackground = if (background > 0) (detail / background).toFloat() else 0f,
            )
        }

        private fun hue(r: Float, g: Float, b: Float, hi: Float, chroma: Float): Float {
            val h = when (hi) {
                r -> (g - b) / chroma
                g -> 2f + (b - r) / chroma
                else -> 4f + (r - g) / chroma
            } * 60f
            return if (h < 0f) h + 360f else h
        }

        private fun percentile(histogram: IntArray, total: Int, share: Float): Float {
            var seen = 0
            for (i in histogram.indices) {
                seen += histogram[i]
                if (seen > total * share) return i / 255f
            }
            return 1f
        }
    }
}
