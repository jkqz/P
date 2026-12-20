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
    NOIR("Noir"),
    ;

    /** The look's colour function on linear-ish 0..1 RGB. Writes the result into [out]. */
    internal fun grade(r: Float, g: Float, b: Float, out: FloatArray) {
        when (this) {
            NONE -> set(out, r, g, b)
            CINEMATIC -> cinematic(r, g, b, out)
            FADED_FILM -> fadedFilm(r, g, b, out)
            DYSTOPIAN -> dystopian(r, g, b, out)
            CYBERPUNK -> cyberpunk(r, g, b, out)
            NOIR -> noir(r, g, b, out)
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
    gradientMap(sCurve(l, 0.5f), m)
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

private fun gradientMap(t: Float, out: FloatArray) {
    for (i in 1 until neonStops.size) {
        val a = neonStops[i - 1]
        val b = neonStops[i]
        if (t <= b[0] || i == neonStops.size - 1) {
            val k = clamp01((t - a[0]) / (b[0] - a[0]))
            set(out, lerp(a[1], b[1], k), lerp(a[2], b[2], k), lerp(a[3], b[3], k))
            return
        }
    }
}

/** High-contrast black and white with a hint of cold. */
private fun noir(r: Float, g: Float, b: Float, out: FloatArray) {
    val l = crush(sCurve(sCurve(luma(r, g, b), 1.0f), 0.4f), 0.03f)
    set(out, l * 0.98f, l * 0.99f, min(1f, l * 1.02f))
}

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
