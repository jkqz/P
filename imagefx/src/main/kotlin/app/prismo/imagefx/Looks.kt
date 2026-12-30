package app.prismo.imagefx

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** A colour grade. Each look also suggests texture effects to go with it (see [EditSettings.withLook]). */
enum class Look(val label: String) {
    NONE("Original"),
    CINEMATIC("Cinematic"),
    FADED_FILM("Faded film"),
    DYSTOPIAN("Dystopian"),
    CYBERPUNK("Cyberpunk"),
    VAPORWAVE("Vaporwave"),
    MATRIX("Matrix"),
    GOLDEN_HOUR("Golden hour"),
    ARCTIC("Arctic"),
    INFRARED("Infrared"),
    NOIR("Noir"),
    DREAMY("Dreamy"),
    CAMCORDER("Camcorder"),
    RAIN_CITY("Rain city"),
    DISPOSABLE("Disposable"),
    SURVEILLANCE("Surveillance"),
    NIGHT_VISION("Night vision"),
    THERMAL("Thermal"),
    ;

    /** The look's colour function on linear-ish 0..1 RGB. Writes the result into [out]. */
    internal fun grade(r: Float, g: Float, b: Float, out: FloatArray) {
        when (this) {
            NONE -> set(out, r, g, b)
            CINEMATIC -> cinematic(r, g, b, out)
            FADED_FILM -> fadedFilm(r, g, b, out)
            DYSTOPIAN -> dystopian(r, g, b, out)
            CYBERPUNK -> cyberpunk(r, g, b, out)
            VAPORWAVE -> vaporwave(r, g, b, out)
            MATRIX -> matrix(r, g, b, out)
            GOLDEN_HOUR -> goldenHour(r, g, b, out)
            ARCTIC -> arctic(r, g, b, out)
            INFRARED -> infrared(r, g, b, out)
            NOIR -> noir(r, g, b, out)
            DREAMY -> dreamy(r, g, b, out)
            CAMCORDER -> camcorder(r, g, b, out)
            RAIN_CITY -> rainCity(r, g, b, out)
            DISPOSABLE -> disposable(r, g, b, out)
            SURVEILLANCE -> surveillance(r, g, b, out)
            NIGHT_VISION -> nightVision(r, g, b, out)
            THERMAL -> gradientMap(heatStops, luma(r, g, b), out)
        }
        out[0] = clamp01(out[0]); out[1] = clamp01(out[1]); out[2] = clamp01(out[2])
    }
}

// ---- Grades ---------------------------------------------------------------

/** Teal shadows, warm highlights, gentle S-curve and slightly lifted blacks. */
private fun cinematic(r0: Float, g0: Float, b0: Float, out: FloatArray) {
    var r = sCurve(r0, 0.6f)
    var g = sCurve(g0, 0.6f)
    var b = sCurve(b0, 0.6f)
    val l = luma(r, g, b)
    // Saturation down a touch so the split tone reads.
    r = lerp(l, r, 0.85f); g = lerp(l, g, 0.85f); b = lerp(l, b, 0.85f)
    val sh = (1f - l).pow(1.5f)
    val hi = l.pow(1.5f)
    r += -0.06f * sh + 0.07f * hi
    g += 0.025f * sh + 0.015f * hi
    b += 0.07f * sh - 0.06f * hi
    set(out, fade(r, 0.03f), fade(g, 0.03f), fade(b, 0.035f))
}

/** Muted, cool, lifted-black film look like an expired roll. */
private fun fadedFilm(r0: Float, g0: Float, b0: Float, out: FloatArray) {
    var r = sCurve(r0, 0.2f) * 1.02f
    var g = sCurve(g0, 0.2f) * 1.02f
    var b = sCurve(b0, 0.2f) * 1.02f
    val l = luma(r, g, b)
    r = lerp(l, r, 0.7f); g = lerp(l, g, 0.7f); b = lerp(l, b, 0.7f)
    val sh = 1f - l
    r += -0.025f * sh - 0.01f * l
    g += 0.01f * sh + 0.02f * l
    b += 0.045f * sh + 0.015f * l
    set(out, fade(r, 0.08f), fade(g, 0.085f), fade(b, 0.1f))
}

/** Bleached, sickly green-yellow, crushed blacks, hard contrast. */
private fun dystopian(r0: Float, g0: Float, b0: Float, out: FloatArray) {
    var r = r0 * 0.93f
    var g = g0 * 0.93f
    var b = b0 * 0.93f
    val l0 = luma(r, g, b)
    r = lerp(l0, r, 0.3f); g = lerp(l0, g, 0.3f); b = lerp(l0, b, 0.3f)
    r = crush(sCurve(r, 1.0f), 0.05f)
    g = crush(sCurve(g, 1.0f), 0.05f)
    b = crush(sCurve(b, 1.0f), 0.05f)
    // Toxic tint: pull blue out, push green, olive shadows, dirty-yellow highlights.
    val l = luma(r, g, b)
    r = r * 0.97f + 0.03f * l
    g = g * 1.02f + 0.02f * (1f - l) * l
    b = b * 0.78f
    r += 0.02f * l * l
    g += 0.025f * (1f - l) * 0.5f
    set(out, r, g, b)
}

/** Neon gradient map (violet shadows, hot magenta mids, cyan highlights) mixed with boosted colour. */
private fun cyberpunk(r0: Float, g0: Float, b0: Float, out: FloatArray) {
    val l = luma(r0, g0, b0)
    // Hue push: warm colours toward magenta, greens toward cyan.
    var r = r0
    var g = g0
    var b = b0
    val warm = max(0f, r - b) * (1f - abs(r - g))
    val green = max(0f, g - max(r, b))
    r += -0.1f * green
    b += 0.6f * warm + 0.5f * green
    g += -0.35f * warm + 0.15f * green
    val l2 = luma(r, g, b)
    r = lerp(l2, r, 1.35f); g = lerp(l2, g, 1.35f); b = lerp(l2, b, 1.35f)
    // Gradient map from luminance.
    val m = FloatArray(3)
    gradientMap(neonStops, sCurve(l, 0.5f), m)
    set(
        out,
        sCurve(lerp(r, m[0], 0.55f), 0.4f),
        sCurve(lerp(g, m[1], 0.55f), 0.4f),
        sCurve(lerp(b, m[2], 0.55f), 0.4f),
    )
}

private val neonStops = arrayOf(
    floatArrayOf(0.00f, 0.03f, 0.01f, 0.10f),
    floatArrayOf(0.25f, 0.14f, 0.05f, 0.45f),
    floatArrayOf(0.45f, 0.78f, 0.12f, 0.66f),
    floatArrayOf(0.62f, 0.38f, 0.30f, 0.95f),
    floatArrayOf(0.82f, 0.25f, 0.88f, 1.00f),
    floatArrayOf(1.00f, 0.90f, 1.00f, 1.00f),
)

/** Maps a 0..1 value through colour stops of the form (position, r, g, b). */
private fun gradientMap(stops: Array<FloatArray>, t: Float, out: FloatArray) {
    for (i in 1 until stops.size) {
        val a = stops[i - 1]
        val b = stops[i]
        if (t <= b[0] || i == stops.size - 1) {
            val k = clamp01((t - a[0]) / (b[0] - a[0]))
            set(out, lerp(a[1], b[1], k), lerp(a[2], b[2], k), lerp(a[3], b[3], k))
            return
        }
    }
}

private val vaporStops = arrayOf(
    floatArrayOf(0.00f, 0.16f, 0.06f, 0.30f),
    floatArrayOf(0.35f, 0.55f, 0.22f, 0.68f),
    floatArrayOf(0.60f, 1.00f, 0.50f, 0.74f),
    floatArrayOf(0.82f, 0.50f, 0.92f, 0.95f),
    floatArrayOf(1.00f, 1.00f, 0.96f, 0.98f),
)

/** Pastel pink and teal, lifted purple blacks: 80s mall at dusk. */
private fun vaporwave(r: Float, g: Float, b: Float, out: FloatArray) {
    val l = luma(r, g, b)
    val m = FloatArray(3)
    gradientMap(vaporStops, l, m)
    val sat = 1.15f
    set(
        out,
        fade(lerp(lerp(l, r, sat), m[0], 0.6f), 0.06f),
        fade(lerp(lerp(l, g, sat), m[1], 0.6f), 0.03f),
        fade(lerp(lerp(l, b, sat), m[2], 0.6f), 0.1f),
    )
}

/** Phosphor green monochrome with a little original colour bleeding through. */
private fun matrix(r: Float, g: Float, b: Float, out: FloatArray) {
    val l = sCurve(luma(r, g, b), 0.7f)
    val gr = l.pow(0.85f)
    set(
        out,
        lerp(l.pow(1.6f) * 0.35f, r, 0.12f),
        lerp(gr, g, 0.12f),
        lerp(l.pow(1.4f) * 0.4f, b, 0.12f),
    )
}

/** Warm, glowing, slightly hazy sunset light. */
private fun goldenHour(r0: Float, g0: Float, b0: Float, out: FloatArray) {
    var r = sCurve(r0, 0.3f) * 1.07f + 0.03f
    var g = sCurve(g0, 0.3f) * 1.0f + 0.012f
    var b = sCurve(b0, 0.3f) * 0.8f
    val l = luma(r, g, b)
    r = lerp(l, r, 1.12f); g = lerp(l, g, 1.12f); b = lerp(l, b, 1.12f)
    r += 0.05f * l * l
    g += 0.02f * l * l
    set(out, fade(r, 0.02f), fade(g, 0.015f), fade(b, 0.02f))
}

/** Cold, desaturated, clean whites with icy blue shadows. */
private fun arctic(r0: Float, g0: Float, b0: Float, out: FloatArray) {
    val l0 = luma(r0, g0, b0)
    var r = lerp(l0, r0, 0.45f)
    var g = lerp(l0, g0, 0.45f)
    var b = lerp(l0, b0, 0.45f)
    r = sCurve(r * 0.9f, 0.3f)
    g = sCurve(g * 0.98f, 0.3f)
    b = sCurve(b * 1.06f + 0.04f, 0.3f)
    set(out, fade(r, 0.04f), fade(g, 0.06f), fade(b, 0.09f))
}

/** False-colour infrared film: foliage turns hot pink and red, skies go deep. */
private fun infrared(r: Float, g: Float, b: Float, out: FloatArray) {
    // Rough Aerochrome channel swap: green drives red, red drives green.
    var nr = g * 1.05f + r * 0.15f
    var ng = r * 0.75f + b * 0.1f
    var nb = b * 0.9f + g * 0.1f
    val l = luma(nr, ng, nb)
    nr = lerp(l, nr, 1.25f); ng = lerp(l, ng, 1.25f); nb = lerp(l, nb, 1.25f)
    set(out, sCurve(nr, 0.5f), sCurve(ng, 0.5f), sCurve(nb, 0.5f))
}

/** High-contrast black and white with a hint of cold. */
private fun noir(r: Float, g: Float, b: Float, out: FloatArray) {
    val l = crush(sCurve(sCurve(luma(r, g, b), 1.0f), 0.4f), 0.03f)
    set(out, l * 0.98f, l * 0.99f, min(1f, l * 1.02f))
}

/** Soft pastel: low contrast, lilac shadows, pink-cream highlights. */
private fun dreamy(r0: Float, g0: Float, b0: Float, out: FloatArray) {
    val l0 = luma(r0, g0, b0)
    var r = lerp(l0, r0, 0.8f)
    var g = lerp(l0, g0, 0.8f)
    var b = lerp(l0, b0, 0.8f)
    r = sCurve(r, -0.25f); g = sCurve(g, -0.25f); b = sCurve(b, -0.25f)
    val l = luma(r, g, b)
    val sh = 1f - l
    r += 0.04f * sh + 0.05f * l
    g += -0.01f * sh + 0.01f * l
    b += 0.09f * sh + 0.02f * l
    set(out, fade(r, 0.1f), fade(g, 0.07f), fade(b, 0.12f))
}

/** Consumer video: hot saturated colour, magenta cast, clipped highlights, milky blacks. */
private fun camcorder(r0: Float, g0: Float, b0: Float, out: FloatArray) {
    val l0 = luma(r0, g0, b0)
    var r = lerp(l0, r0, 1.3f) * 1.08f + 0.02f
    var g = lerp(l0, g0, 1.3f) * 1.0f
    var b = lerp(l0, b0, 1.3f) * 1.04f + 0.02f
    r = sCurve(r, 0.35f); g = sCurve(g, 0.35f); b = sCurve(b, 0.35f)
    set(out, fade(r, 0.06f), fade(g, 0.04f), fade(b, 0.07f))
}

/** Wet night streets: deep teal shadows, sodium-orange lights, cool everything else. */
private fun rainCity(r0: Float, g0: Float, b0: Float, out: FloatArray) {
    var r = sCurve(r0 * 0.92f, 0.5f)
    var g = sCurve(g0 * 0.95f, 0.5f)
    var b = sCurve(b0, 0.5f)
    val l = luma(r, g, b)
    r = lerp(l, r, 0.75f); g = lerp(l, g, 0.75f); b = lerp(l, b, 0.75f)
    val sh = (1f - l).pow(2f)
    val hi = smoothstep(0.55f, 1f, l)
    r += -0.06f * sh + 0.12f * hi
    g += 0.03f * sh + 0.04f * hi
    b += 0.07f * sh - 0.08f * hi
    set(out, crush(r, 0.02f), crush(g, 0.01f), fade(b, 0.03f))
}

/** Flash-lit disposable camera film: warm punchy colour and green-tinged shadows. */
private fun disposable(r0: Float, g0: Float, b0: Float, out: FloatArray) {
    var r = sCurve(r0 * 1.06f + 0.02f, 0.45f)
    var g = sCurve(g0 * 1.02f + 0.01f, 0.45f)
    var b = sCurve(b0 * 0.9f, 0.45f)
    val l = luma(r, g, b)
    r = lerp(l, r, 1.2f); g = lerp(l, g, 1.2f); b = lerp(l, b, 1.2f)
    val sh = (1f - l).pow(2f)
    g += 0.035f * sh
    b += 0.01f * sh
    set(out, fade(r, 0.035f), fade(g, 0.045f), fade(b, 0.04f))
}

/** Cheap security camera: almost no colour, a cold green cast, milky blacks and blown highlights. */
private fun surveillance(r0: Float, g0: Float, b0: Float, out: FloatArray) {
    val l = luma(r0, g0, b0)
    val r = sCurve(lerp(l, r0, 0.22f) * 1.06f, 0.35f)
    val g = sCurve(lerp(l, g0, 0.22f) * 1.12f, 0.35f)
    val b = sCurve(lerp(l, b0, 0.22f) * 1.07f, 0.35f)
    set(out, fade(r * 0.94f, 0.04f), fade(g, 0.065f), fade(b * 0.97f, 0.06f))
}

/** Image-intensifier phosphor: no true black, and lights burn out to a pale green-white. */
private fun nightVision(r: Float, g: Float, b: Float, out: FloatArray) {
    val l = sCurve(luma(r, g, b), 0.45f)
    val burn = smoothstep(0.65f, 1f, l)
    set(out, 0.02f + 0.3f * l * l + 0.48f * burn, 0.09f + 0.9f * l, 0.05f + 0.34f * l + 0.32f * burn)
}

/** A thermal camera's palette, cold to hot (see [SensorFx] for how the photo becomes heat). */
private val heatStops = arrayOf(
    floatArrayOf(0.00f, 0.01f, 0.01f, 0.10f),
    floatArrayOf(0.16f, 0.08f, 0.06f, 0.50f),
    floatArrayOf(0.32f, 0.10f, 0.42f, 0.78f),
    floatArrayOf(0.45f, 0.42f, 0.12f, 0.66f),
    floatArrayOf(0.60f, 0.90f, 0.14f, 0.26f),
    floatArrayOf(0.75f, 1.00f, 0.52f, 0.05f),
    floatArrayOf(0.89f, 1.00f, 0.90f, 0.22f),
    floatArrayOf(1.00f, 1.00f, 1.00f, 0.92f),
)

// ---- Curve helpers ----------------------------------------------------------

private fun set(out: FloatArray, r: Float, g: Float, b: Float) {
    out[0] = r; out[1] = g; out[2] = b
}

/** Blend between identity (0) and a smoothstep S-curve (1). */
private fun sCurve(x: Float, amount: Float): Float {
    val c = clamp01(x)
    return c + amount * (c * c * (3f - 2f * c) - c)
}

/** Lift blacks so the darkest value is [lift]. */
private fun fade(x: Float, lift: Float): Float = lift + clamp01(x) * (1f - lift)

/** Push everything below [point] to black. */
private fun crush(x: Float, point: Float): Float = clamp01((x - point) / (1f - point))

// ---- 3D LUT ----------------------------------------------------------------

/**
 * A baked 3D colour lookup table. Evaluating a look per pixel would be slow;
 * baking it once into a 33³ grid and interpolating keeps rendering fast.
 */
internal class Lut3D(look: Look, private val size: Int = 33) {
    private val data = FloatArray(size * size * size * 3)

    init {
        val tmp = FloatArray(3)
        val step = 1f / (size - 1)
        var i = 0
        for (bi in 0 until size) for (gi in 0 until size) for (ri in 0 until size) {
            look.grade(ri * step, gi * step, bi * step, tmp)
            data[i++] = tmp[0]; data[i++] = tmp[1]; data[i++] = tmp[2]
        }
    }

    /** Maps one packed pixel through the table (trilinear interpolation). */
    fun map(p: Int, out: FloatArray) {
        val s = (size - 1) / 255f
        val fr = red(p) * s
        val fg = green(p) * s
        val fb = blue(p) * s
        val r0 = min(fr.toInt(), size - 2)
        val g0 = min(fg.toInt(), size - 2)
        val b0 = min(fb.toInt(), size - 2)
        val tr = fr - r0
        val tg = fg - g0
        val tb = fb - b0
        for (c in 0 until 3) {
            val c000 = at(r0, g0, b0, c)
            val c100 = at(r0 + 1, g0, b0, c)
            val c010 = at(r0, g0 + 1, b0, c)
            val c110 = at(r0 + 1, g0 + 1, b0, c)
            val c001 = at(r0, g0, b0 + 1, c)
            val c101 = at(r0 + 1, g0, b0 + 1, c)
            val c011 = at(r0, g0 + 1, b0 + 1, c)
            val c111 = at(r0 + 1, g0 + 1, b0 + 1, c)
            val x00 = lerp(c000, c100, tr)
            val x10 = lerp(c010, c110, tr)
            val x01 = lerp(c001, c101, tr)
            val x11 = lerp(c011, c111, tr)
            out[c] = lerp(lerp(x00, x10, tg), lerp(x01, x11, tg), tb)
        }
    }

    private fun at(r: Int, g: Int, b: Int, c: Int): Float = data[((b * size + g) * size + r) * 3 + c]

    companion object {
        private val cache = HashMap<Look, Lut3D>()

        @Synchronized
        fun of(look: Look): Lut3D = cache.getOrPut(look) { Lut3D(look) }
    }
}
