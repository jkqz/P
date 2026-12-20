package app.prismo.imagefx

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * An additive light layer at reduced resolution. Flares and leaks are smooth,
 * so they are drawn small and stretched over the photo with bilinear filtering.
 */
internal class LightLayer(val width: Int, val height: Int) {
    val r = FloatArray(width * height)
    val g = FloatArray(width * height)
    val b = FloatArray(width * height)
    val longEdge: Int get() = max(width, height)

    /** Adds [intensity] * [color] at a pixel. */
    inline fun add(i: Int, intensity: Float, color: FloatArray) {
        r[i] += intensity * color[0]
        g[i] += intensity * color[1]
        b[i] += intensity * color[2]
    }

    /**
     * Loops over the pixels within [radius] of (cx, cy) and passes the distance.
     * Rows run in parallel; [body] must only write to pixel `i`.
     */
    inline fun around(cx: Float, cy: Float, radius: Float, crossinline body: (i: Int, dx: Float, dy: Float, d: Float) -> Unit) {
        val x0 = max(0, (cx - radius).toInt())
        val x1 = min(width - 1, (cx + radius).toInt() + 1)
        val y0 = max(0, (cy - radius).toInt())
        val y1 = min(height - 1, (cy + radius).toInt() + 1)
        if (x1 < x0 || y1 < y0) return
        Parallel.ranges(y1 - y0 + 1, x1 - x0 + 1) { a, b ->
            for (y in y0 + a until y0 + b) {
                val dy = y - cy
                for (x in x0..x1) {
                    val dx = x - cx
                    body(y * width + x, dx, dy, sqrt(dx * dx + dy * dy))
                }
            }
        }
    }

    /** Screen-blends the layer, scaled by [gain], over [img]. */
    fun screenOnto(img: Image, gain: Float): Image {
        val out = IntArray(img.pixels.size)
        val sx = width.toFloat() / img.width
        val sy = height.toFloat() / img.height
        val xs0 = IntArray(img.width)
        val xs1 = IntArray(img.width)
        val txs = FloatArray(img.width)
        for (x in 0 until img.width) {
            val fx = ((x + 0.5f) * sx - 0.5f).coerceIn(0f, (width - 1).toFloat())
            xs0[x] = fx.toInt()
            xs1[x] = min(xs0[x] + 1, width - 1)
            txs[x] = fx - xs0[x]
        }
        Parallel.rows(img.width, img.height) { ya, yb -> for (y in ya until yb) {
            val fy = ((y + 0.5f) * sy - 0.5f).coerceIn(0f, (height - 1).toFloat())
            val y0 = fy.toInt()
            val y1 = min(y0 + 1, height - 1)
            val ty = fy - y0
            val row0 = y0 * width
            val row1 = y1 * width
            for (x in 0 until img.width) {
                val tx = txs[x]
                val i00 = row0 + xs0[x]
                val i10 = row0 + xs1[x]
                val i01 = row1 + xs0[x]
                val i11 = row1 + xs1[x]
                val lr = lerp(lerp(r[i00], r[i10], tx), lerp(r[i01], r[i11], tx), ty) * gain
                val lg = lerp(lerp(g[i00], g[i10], tx), lerp(g[i01], g[i11], tx), ty) * gain
                val lb = lerp(lerp(b[i00], b[i10], tx), lerp(b[i01], b[i11], tx), ty) * gain
                val p = img.pixels[y * img.width + x]
                out[y * img.width + x] = rgb(screen(red(p), lr), screen(green(p), lg), screen(blue(p), lb))
            }
        } }
        return Image(img.width, img.height, out)
    }

    private fun screen(a: Int, light: Float): Int = a + ((255 - a) * clamp01(light)).toInt()

    companion object {
        fun fit(img: Image, maxEdge: Int): LightLayer {
            val scale = min(1f, maxEdge.toFloat() / img.longEdge)
            return LightLayer(max(1, (img.width * scale).roundToInt()), max(1, (img.height * scale).roundToInt()))
        }
    }
}

/** Light effects: lens flares, light leaks, halation and holographic sheen. */
object LightFx {

    private val WARM_WHITE = floatArrayOf(1f, 0.93f, 0.82f)
    private val ANAMORPHIC_BLUE = floatArrayOf(0.35f, 0.62f, 1f)
    private val TEAL = floatArrayOf(0.2f, 0.85f, 0.8f)
    private val VIOLET = floatArrayOf(0.6f, 0.35f, 1f)
    private val AMBER = floatArrayOf(1f, 0.6f, 0.2f)
    private val GREEN = floatArrayOf(0.4f, 1f, 0.45f)
    private val MAGENTA = floatArrayOf(1f, 0.3f, 0.8f)

    /**
     * Finds the brightest area of the photo, a natural place for a light source.
     * Returns a normalized position; dark photos get the top-right corner.
     */
    fun brightestSpot(src: Image): Pair<Float, Float> {
        val small = Ops.blur(Ops.fit(src, 64), 3f)
        var best = -1f
        var bestI = 0
        for (i in small.pixels.indices) {
            val p = small.pixels[i]
            val l = luma(red(p) / 255f, green(p) / 255f, blue(p) / 255f)
            // Light sources sit higher in a frame more often than not.
            val y = (i / small.width).toFloat() / small.height
            val score = l - 0.08f * y
            if (score > best) { best = score; bestI = i }
        }
        if (best < 0.35f) return 0.78f to 0.18f
        return ((bestI % small.width) + 0.5f) / small.width to ((bestI / small.width) + 0.5f) / small.height
    }

    fun lensFlare(src: Image, style: FlareStyle, amount: Float, posX: Float?, posY: Float?): Image {
        if (style == FlareStyle.OFF || amount <= 0f) return src
        val layer = LightLayer.fit(src, 900)
        val (nx, ny) = if (posX != null && posY != null) posX to posY else brightestSpot(src)
        val fx = nx * layer.width
        val fy = ny * layer.height
        val d = layer.longEdge.toFloat()
        // Ghosts sit on the line from the light through the centre of the frame.
        val vx = layer.width / 2f - fx
        val vy = layer.height / 2f - fy
        fun ghost(t: Float, radius: Float, color: FloatArray, intensity: Float) =
            disc(layer, fx + vx * t, fy + vy * t, radius * d, color, intensity)

        when (style) {
            FlareStyle.ANAMORPHIC -> {
                core(layer, fx, fy, d, WARM_WHITE, 1f)
                streak(layer, fx, fy, d * 0.7f, d * 0.005f, ANAMORPHIC_BLUE, 2f)
                streak(layer, fx, fy, d * 0.35f, d * 0.02f, ANAMORPHIC_BLUE, 0.4f)
                ghost(0.7f, 0.02f, ANAMORPHIC_BLUE, 0.25f)
                ghost(1.35f, 0.045f, TEAL, 0.14f)
                ghost(1.7f, 0.016f, ANAMORPHIC_BLUE, 0.3f)
                ghost(2.3f, 0.08f, VIOLET, 0.08f)
            }
            FlareStyle.PRISM -> {
                core(layer, fx, fy, d, WARM_WHITE, 0.9f)
                ring(layer, fx, fy, d * 0.09f, d * 0.006f, 0.35f)
                val colors = arrayOf(MAGENTA, AMBER, GREEN, TEAL, ANAMORPHIC_BLUE, VIOLET, AMBER)
                val ts = floatArrayOf(0.45f, 0.8f, 1.1f, 1.4f, 1.75f, 2.1f, 2.6f)
                val rs = floatArrayOf(0.02f, 0.035f, 0.015f, 0.05f, 0.025f, 0.07f, 0.04f)
                for (i in ts.indices) ghost(ts[i], rs[i], colors[i], 0.18f)
                ring(layer, fx + vx * 2f, fy + vy * 2f, d * 0.16f, d * 0.012f, 0.12f)
            }
            FlareStyle.STARBURST -> {
                core(layer, fx, fy, d * 1.3f, WARM_WHITE, 1.1f)
                rays(layer, fx, fy, 6, d * 0.12f, WARM_WHITE, 0.9f, 0.3f)
                rays(layer, fx, fy, 12, d * 0.06f, ANAMORPHIC_BLUE, 0.4f, 0.05f)
                ghost(1.5f, 0.03f, AMBER, 0.15f)
                ghost(2.1f, 0.05f, GREEN, 0.08f)
            }
            FlareStyle.HALO -> {
                core(layer, fx, fy, d * 1.2f, WARM_WHITE, 1f)
                ring(layer, fx, fy, d * 0.24f, d * 0.02f, 0.3f)
                ghost(1.2f, 0.06f, AMBER, 0.12f)
                ghost(1.8f, 0.025f, MAGENTA, 0.2f)
            }
            FlareStyle.OFF -> Unit
        }
        return layer.screenOnto(src, amount)
    }

    private fun core(layer: LightLayer, cx: Float, cy: Float, d: Float, color: FloatArray, intensity: Float) {
        val tight = d * 0.025f
        val wide = d * 0.11f
        layer.around(cx, cy, wide * 6f) { i, _, _, dist ->
            val t = dist / tight
            layer.add(i, intensity * (exp(-t * t) + 0.35f * exp(-dist / wide)), color)
        }
    }

    private fun streak(layer: LightLayer, cx: Float, cy: Float, length: Float, thickness: Float, color: FloatArray, intensity: Float) {
        val y0 = max(0, (cy - thickness * 4f).toInt())
        val y1 = min(layer.height - 1, (cy + thickness * 4f).toInt() + 1)
        if (y1 < y0) return
        // The horizontal falloff is the same on every row.
        val falloff = FloatArray(layer.width) { x -> exp(-abs(x - cx) / length) }
        Parallel.ranges(y1 - y0 + 1, layer.width) { a, b ->
            for (y in y0 + a until y0 + b) {
                val t = (y - cy) / thickness
                val v = intensity * exp(-t * t)
                for (x in 0 until layer.width) layer.add(y * layer.width + x, v * falloff[x], color)
            }
        }
    }

    private fun disc(layer: LightLayer, cx: Float, cy: Float, radius: Float, color: FloatArray, intensity: Float) {
        layer.around(cx, cy, radius) { i, _, _, dist ->
            val edge = 1f - smoothstep(radius * 0.8f, radius, dist)
            if (edge > 0f) {
                val rim = 0.55f + 0.45f * (dist / radius).pow(2)
                layer.add(i, intensity * edge * rim, color)
            }
        }
    }

    /** A ring with chromatic fringes: red on the outside, blue on the inside. */
    private fun ring(layer: LightLayer, cx: Float, cy: Float, radius: Float, width: Float, intensity: Float) {
        layer.around(cx, cy, radius * 1.1f + width * 3f) { i, _, _, dist ->
            val tr = (dist - radius * 1.04f) / width
            val tg = (dist - radius) / width
            val tb = (dist - radius * 0.96f) / width
            layer.r[i] += intensity * exp(-tr * tr)
            layer.g[i] += intensity * exp(-tg * tg)
            layer.b[i] += intensity * exp(-tb * tb)
        }
    }

    private fun rays(
        layer: LightLayer, cx: Float, cy: Float, count: Int, length: Float,
        color: FloatArray, intensity: Float, rotation: Float,
    ) {
        val half = count / 2f
        layer.around(cx, cy, length * 5f) { i, dx, dy, dist ->
            val angle = atan2(dy, dx) + rotation
            val ray = abs(cos(angle * half)).pow(80f)
            layer.add(i, intensity * ray * exp(-dist / length), color)
        }
    }

    /** Warm light bleeding in from the edges, like a camera back opened too early. */
    fun lightLeak(src: Image, amount: Float, seed: Int = 5): Image {
        if (amount <= 0f) return src
        val layer = LightLayer.fit(src, 64)
        val rnd = Random(seed)
        val palette = arrayOf(
            floatArrayOf(1f, 0.42f, 0.1f),
            floatArrayOf(1f, 0.15f, 0.12f),
            floatArrayOf(1f, 0.25f, 0.55f),
            floatArrayOf(1f, 0.72f, 0.28f),
        )
        val d = layer.longEdge.toFloat()
        repeat(3) { k ->
            // Hug the left or right edge.
            val side = if ((k + seed) % 2 == 0) -0.05f else 1.05f
            val cx = side * layer.width + (rnd.nextFloat() - 0.5f) * 0.15f * layer.width
            val cy = rnd.nextFloat() * layer.height
            val sigma = d * (0.22f + rnd.nextFloat() * 0.25f)
            val color = palette[rnd.nextInt(palette.size)]
            layer.around(cx, cy, sigma * 3f) { i, _, _, dist ->
                val t = dist / sigma
                layer.add(i, 0.85f * exp(-t * t), color)
            }
        }
        return layer.screenOnto(src, amount)
    }

    /** The red-orange glow film stock gives bright edges. */
    fun halation(src: Image, amount: Float): Image {
        if (amount <= 0f) return src
        val bright = Image(src.width, src.height, Parallel.pixels(src.width, src.height) { i ->
            val p = src.pixels[i]
            val l = luma(red(p) / 255f, green(p) / 255f, blue(p) / 255f)
            val k = smoothstep(0.62f, 0.95f, l) * 255f
            rgb(k.toInt(), (k * 0.32f).toInt(), (k * 0.12f).toInt())
        })
        val halo = Ops.blur(bright, src.longEdge * 0.009f)
        val gain = amount * 1.6f
        val out = Parallel.pixels(src.width, src.height) { i ->
            val p = src.pixels[i]
            val h = halo.pixels[i]
            rgb(
                red(p) + ((255 - red(p)) * clamp01(red(h) / 255f * gain)).toInt(),
                green(p) + ((255 - green(p)) * clamp01(green(h) / 255f * gain)).toInt(),
                blue(p) + ((255 - blue(p)) * clamp01(blue(h) / 255f * gain)).toInt(),
            )
        }
        return Image(src.width, src.height, out)
    }

    /** Iridescent rainbow sheen that follows the light, like holographic foil. */
    fun holographic(src: Image, amount: Float): Image {
        if (amount <= 0f) return src
        val d = src.longEdge.toFloat()
        val out = IntArray(src.pixels.size)
        Parallel.rows(src.width, src.height) { y0, y1 -> for (y in y0 until y1) {
            for (x in 0 until src.width) {
                val i = y * src.width + x
                val p = src.pixels[i]
                val l = luma(red(p) / 255f, green(p) / 255f, blue(p) / 255f)
                val hue = (x * 0.6f + y) / (d * 0.45f) + l * 1.2f
                val hr = cosWave(hue)
                val hg = cosWave(hue - 0.33f)
                val hb = cosWave(hue - 0.67f)
                val w = amount * 0.55f * (0.25f + 0.75f * l)
                out[i] = rgb(
                    red(p) + ((255 - red(p)) * hr * w).toInt(),
                    green(p) + ((255 - green(p)) * hg * w).toInt(),
                    blue(p) + ((255 - blue(p)) * hb * w).toInt(),
                )
            }
        } }
        return Image(src.width, src.height, out)
    }

    private const val WAVE_STEPS = 1024
    private val WAVE = FloatArray(WAVE_STEPS) { 0.5f + 0.5f * cos(2 * PI * it / WAVE_STEPS).toFloat() }

    /** 0.5 + 0.5 cos(2π t) from a table: the sheen needs smooth colour, not exact trig. */
    private fun cosWave(t: Float): Float {
        val f = t - kotlin.math.floor(t)
        return WAVE[(f * WAVE_STEPS).toInt() and (WAVE_STEPS - 1)]
    }
}
