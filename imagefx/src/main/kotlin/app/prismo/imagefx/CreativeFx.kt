package app.prismo.imagefx

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Two inks: [dark] prints the shadows and [light] the highlights. Both are strong
 * colours of different hues; a near-black shadow would read as a single tint.
 * [MONO] is plain black and white, for colour-pop edits.
 */
enum class Duotone(val label: String, internal val dark: Int, internal val light: Int) {
    OFF("Off", 0, 0),
    MONO("Mono", rgb(8, 8, 10), rgb(245, 245, 240)),
    NEON("Neon", rgb(38, 16, 190), rgb(255, 104, 172)),
    ACID("Acid", rgb(92, 10, 150), rgb(196, 255, 50)),
    INFERNO("Inferno", rgb(168, 0, 72), rgb(255, 206, 48)),
    ICE("Ice", rgb(16, 44, 176), rgb(150, 255, 226)),
    BLOOD("Blood", rgb(160, 0, 22), rgb(255, 222, 196)),
}

/** Dreamy and textural effects: sparkles, bokeh, double exposure, rain on glass, duotone. */
object CreativeFx {

    // ---- Sparkles ----------------------------------------------------------------

    /**
     * Four-point star glints on the brightest highlights, plus a dusting of
     * glitter, like a cross-screen filter and body shimmer.
     */
    fun sparkle(src: Image, amount: Float, seed: Int = 17): Image {
        if (amount <= 0f) return src
        val small = Ops.fit(src, 220)
        val sw = small.width
        val sh = small.height
        val lum = FloatArray(sw * sh) { i ->
            val p = small.pixels[i]
            luma(red(p) / 255f, green(p) / 255f, blue(p) / 255f)
        }
        // Highlights are relative to the photo, so a grey day still gets a few glints.
        val threshold = max(0.3f, percentile(lum, 0.88f))
        val candidates = ArrayList<Int>()
        for (y in 1 until sh - 1) for (x in 1 until sw - 1) {
            val i = y * sw + x
            val v = lum[i]
            if (v < threshold) continue
            if (v >= lum[i - 1] && v >= lum[i + 1] && v >= lum[i - sw] && v >= lum[i + sw]) candidates += i
        }
        val rnd = Random(seed)
        candidates.shuffle(rnd)
        // Drawn once per candidate: a sort whose keys change while it runs can crash.
        val rank = candidates.associateWith { lum[it] + rnd.nextFloat() * 0.08f }
        candidates.sortByDescending { rank.getValue(it) }
        val layer = LightLayer.fit(src, 1400)
        val d = layer.longEdge.toFloat()
        val maxStars = (4 + 20 * amount).toInt()
        val minGap = d * 0.09f
        val placed = ArrayList<Pair<Float, Float>>()
        for (i in candidates) {
            if (placed.size >= maxStars) break
            val cx = ((i % sw) + 0.5f) / sw * layer.width
            val cy = ((i / sw) + 0.5f) / sh * layer.height
            if (placed.any { (px, py) -> (px - cx) * (px - cx) + (py - cy) * (py - cy) < minGap * minGap }) continue
            placed += cx to cy
            val strength = smoothstep(threshold, 1f, lum[i]) * 0.6f + 0.4f
            val size = d * (0.07f + 0.1f * rnd.nextFloat()) * strength
            star(layer, cx, cy, size, tint(small.pixels[i]), 2.2f * strength, rnd.nextFloat() < 0.4f)
        }
        // Glitter: tiny points scattered over brighter areas.
        val specks = (250 * amount * amount + 60 * amount).toInt()
        repeat(specks) {
            val x = rnd.nextFloat() * layer.width
            val y = rnd.nextFloat() * layer.height
            val v = lum[clampInt((y / layer.height * sh).toInt(), 0, sh - 1) * sw + clampInt((x / layer.width * sw).toInt(), 0, sw - 1)]
            if (rnd.nextFloat() > v * 1.3f) return@repeat
            val size = d * (0.004f + 0.01f * rnd.nextFloat())
            val color = when (rnd.nextInt(4)) {
                0 -> floatArrayOf(1f, 0.85f, 0.95f)
                1 -> floatArrayOf(0.85f, 0.95f, 1f)
                else -> floatArrayOf(1f, 1f, 1f)
            }
            star(layer, x, y, size, color, 1.2f, diagonals = false)
        }
        return layer.screenOnto(src, min(1f, 0.5f + amount * 0.7f))
    }

    /** A soft core with thin horizontal and vertical rays, optionally with shorter diagonal ones. */
    private fun star(layer: LightLayer, cx: Float, cy: Float, size: Float, color: FloatArray, intensity: Float, diagonals: Boolean) {
        val thin = max(0.7f, size * 0.022f)
        val core = max(0.9f, size * 0.06f)
        layer.around(cx, cy, size) { i, dx, dy, dist ->
            val ax = abs(dx)
            val ay = abs(dy)
            var v = exp(-(dist / core) * (dist / core))
            v += exp(-(ay / thin) * (ay / thin)) * exp(-ax / (size * 0.35f))
            v += exp(-(ax / thin) * (ax / thin)) * exp(-ay / (size * 0.35f))
            // A faint halo so the glint blooms a little.
            v += 0.12f * exp(-dist / (size * 0.12f))
            if (diagonals) {
                val u = abs(dx - dy) * 0.7071f
                val w = abs(dx + dy) * 0.7071f
                v += 0.5f * exp(-(u / thin) * (u / thin)) * exp(-w / (size * 0.12f))
                v += 0.5f * exp(-(w / thin) * (w / thin)) * exp(-u / (size * 0.12f))
            }
            layer.add(i, intensity * v, color)
        }
    }

    /** Pale tint of a pixel's colour, so glints pick up the hue of what they sit on. */
    private fun tint(p: Int): FloatArray {
        val r = red(p) / 255f
        val g = green(p) / 255f
        val b = blue(p) / 255f
        val m = max(r, max(g, b)).coerceAtLeast(0.01f)
        return floatArrayOf(0.7f + 0.3f * r / m, 0.7f + 0.3f * g / m, 0.7f + 0.3f * b / m)
    }

    // ---- Bokeh ---------------------------------------------------------------------

    /**
     * Out-of-focus light orbs floating over the background, coloured by the photo.
     * The person (if detected) is mostly kept clear.
     */
    fun bokeh(src: Image, amount: Float, personMask: Mask? = null, seed: Int = 41): Image {
        if (amount <= 0f) return src
        val small = Ops.blur(Ops.fit(src, 96), 4f)
        val sw = small.width
        val sh = small.height
        val person = personMask?.let { MaskRefine.resample(it, sw, sh) }
        val layer = LightLayer.fit(src, 800)
        val d = layer.longEdge.toFloat()
        val rnd = Random(seed)
        val count = (10 + 40 * amount).toInt()
        var tries = 0
        var placed = 0
        while (placed < count && tries < count * 20) {
            tries++
            val nx = rnd.nextFloat()
            val ny = rnd.nextFloat()
            val si = clampInt((ny * sh).toInt(), 0, sh - 1) * sw + clampInt((nx * sw).toInt(), 0, sw - 1)
            val p = small.pixels[si]
            val l = luma(red(p) / 255f, green(p) / 255f, blue(p) / 255f)
            val keep = (0.25f + l) * (1f - 0.85f * (person?.get(si) ?: 0f))
            if (rnd.nextFloat() > keep) continue
            placed++
            val radius = d * (0.015f + 0.05f * rnd.nextFloat() * rnd.nextFloat())
            // Saturated, brightened version of the colour underneath.
            val r = red(p) / 255f
            val g = green(p) / 255f
            val b = blue(p) / 255f
            val lc = luma(r, g, b)
            val color = floatArrayOf(
                clamp01(lerp(lc, r, 1.8f) * 0.7f + 0.35f),
                clamp01(lerp(lc, g, 1.8f) * 0.7f + 0.35f),
                clamp01(lerp(lc, b, 1.8f) * 0.7f + 0.35f),
            )
            orb(layer, nx * layer.width, ny * layer.height, radius, color, 0.3f + 0.45f * rnd.nextFloat())
        }
        return layer.screenOnto(src, min(1f, amount * 1.3f))
    }

    /** A bright-rimmed disc with a soft edge, like an out-of-focus highlight. */
    private fun orb(layer: LightLayer, cx: Float, cy: Float, radius: Float, color: FloatArray, intensity: Float) {
        val soft = max(1f, radius * 0.08f)
        layer.around(cx, cy, radius + soft * 2f) { i, _, _, dist ->
            val inside = 1f - smoothstep(radius - soft, radius + soft, dist)
            if (inside > 0f) {
                val t = dist / radius
                val rim = 0.65f + 0.35f * t * t * t * t
                layer.add(i, intensity * inside * rim, color)
            }
        }
    }

    // ---- Double exposure -----------------------------------------------------------

    /**
     * Blends a mirrored, enlarged copy of the photo over itself, so the scenery
     * ghosts through the darker parts of the subject.
     */
    fun echo(src: Image, amount: Float): Image {
        if (amount <= 0f) return src
        val w = src.width
        val h = src.height
        val ghost = Ops.blur(src, src.longEdge * 0.003f)
        val zoom = 1.3f
        val out = IntArray(w * h)
        val k = min(1f, amount * 1.1f)
        for (y in 0 until h) {
            val gy = ((y - h / 2f) / zoom + h / 2f).toInt().coerceIn(0, h - 1)
            for (x in 0 until w) {
                val gx = ((w - 1 - x - w / 2f) / zoom + w / 2f).toInt().coerceIn(0, w - 1)
                val p = src.pixels[y * w + x]
                val q = ghost.pixels[gy * w + gx]
                // Screen blend: the ghost only ever lightens.
                val r = 255 - (255 - red(p)) * (255 - red(q)) / 255
                val g = 255 - (255 - green(p)) * (255 - green(q)) / 255
                val b = 255 - (255 - blue(p)) * (255 - blue(q)) / 255
                out[y * w + x] = mixPixel(p, rgb(r, g, b), k)
            }
        }
        return Image(w, h, out)
    }

    // ---- Rain on glass -------------------------------------------------------------

    /**
     * Shooting through a rainy window: the glass fogs and softens the scene, and
     * droplets refract a sharp, upside-down view, with clear trails where drops ran.
     */
    fun rain(src: Image, amount: Float, seed: Int = 53): Image {
        if (amount <= 0f) return src
        val w = src.width
        val h = src.height
        val d = src.longEdge.toFloat()
        val fog = Ops.blur(src, d * 0.012f * amount)
        val out = IntArray(w * h)
        val fogMix = 0.25f * amount
        for (i in out.indices) {
            val f = fog.pixels[i]
            out[i] = mixPixel(f, rgb(red(f) + 30, green(f) + 34, blue(f) + 40), fogMix)
        }
        val rnd = Random(seed)
        // Trails: streaks of clear glass that a drop wiped as it ran down.
        repeat((6 + 14 * amount).toInt()) {
            val x = rnd.nextFloat() * w
            val y0 = rnd.nextFloat() * h * 0.7f
            val len = h * (0.1f + 0.35f * rnd.nextFloat())
            val half = d * (0.002f + 0.003f * rnd.nextFloat())
            var cx = x
            var y = y0
            while (y < min(h.toFloat(), y0 + len)) {
                cx += (rnd.nextFloat() - 0.5f) * half * 0.3f
                val yi = y.toInt()
                for (xi in max(0, (cx - half).toInt())..min(w - 1, (cx + half).toInt())) {
                    val edge = 1f - abs(xi - cx) / half
                    if (edge > 0f) out[yi * w + xi] = mixPixel(out[yi * w + xi], src.pixels[yi * w + xi], min(1f, edge * 1.6f))
                }
                y += 1f
            }
        }
        // Droplets, small ones far more common than large ones.
        val drops = (120 + 900 * amount).toInt()
        repeat(drops) {
            val cx = rnd.nextFloat() * w
            val cy = rnd.nextFloat() * h
            val u = rnd.nextFloat()
            val radius = d * (0.0018f + 0.012f * u * u * u)
            val stretch = 1f + 0.35f * rnd.nextFloat()
            drop(src, out, cx, cy, radius, stretch)
        }
        return Image(w, h, out)
    }

    /** One water drop: a tiny inverted lens with a dark lower rim and a highlight. */
    private fun drop(src: Image, out: IntArray, cx: Float, cy: Float, radius: Float, stretch: Float) {
        val w = src.width
        val h = src.height
        val ry = radius * stretch
        val x0 = max(0, (cx - radius).toInt())
        val x1 = min(w - 1, (cx + radius).toInt() + 1)
        val y0 = max(0, (cy - ry).toInt())
        val y1 = min(h - 1, (cy + ry).toInt() + 1)
        // The drop shows a patch of scene several times its size, flipped.
        val view = 3f
        for (y in y0..y1) {
            val ny = (y + 0.5f - cy) / ry
            for (x in x0..x1) {
                val nx = (x + 0.5f - cx) / radius
                val r2 = nx * nx + ny * ny
                if (r2 > 1f) continue
                val r = sqrt(r2)
                val sx = clampInt((cx - nx * radius * view).toInt(), 0, w - 1)
                val sy = clampInt((cy - ny * ry * view).toInt(), 0, h - 1)
                var p = src.pixels[sy * w + sx]
                // Rim: darker toward the bottom edge, where light refracts away.
                val rim = smoothstep(0.65f, 1f, r)
                val shade = 1f - rim * (0.12f + 0.3f * max(0f, ny))
                p = rgb((red(p) * shade).toInt(), (green(p) * shade).toInt(), (blue(p) * shade).toInt())
                // Specular highlight toward the upper left.
                val hx = nx + 0.35f
                val hy = ny + 0.4f
                val spec = exp(-(hx * hx + hy * hy) * 18f) * 0.85f
                p = mixPixel(p, rgb(255, 255, 255), spec)
                val aa = 1f - smoothstep(0.9f, 1f, r)
                out[y * w + x] = mixPixel(out[y * w + x], p, aa)
            }
        }
    }

    // ---- Duotone -------------------------------------------------------------------

    /**
     * Maps brightness onto two colours. With [backgroundOnly] and a detected person,
     * the person keeps their natural colour (colour pop).
     */
    fun duotone(src: Image, style: Duotone, amount: Float, personMask: Mask?, backgroundOnly: Boolean): Image {
        if (style == Duotone.OFF || amount <= 0f) return src
        val keep = if (backgroundOnly && personMask != null) MaskRefine.refine(src, personMask) else null
        val ramp = duotoneRamp(src, style, keep)
        val out = IntArray(src.pixels.size)
        for (i in out.indices) {
            val p = src.pixels[i]
            val k = amount * (1f - (keep?.get(i) ?: 0f))
            out[i] = mixPixel(p, ramp[toneOf(p)], k)
        }
        return Image(src.width, src.height, out)
    }

    /** Brightness in fine steps, so smooth skies don't band. */
    private const val TONES = 1024

    private fun toneOf(p: Int): Int =
        (luma(red(p) / 255f, green(p) / 255f, blue(p) / 255f) * (TONES - 1) + 0.5f).toInt().coerceIn(0, TONES - 1)

    /**
     * The colour for each brightness. The split between the two inks follows the photo's
     * own tones, so a dark or a bright photo still gets a good share of both. Areas in
     * [keep] stay as they are, so they don't count. Mono keeps the photo's own exposure.
     */
    private fun duotoneRamp(src: Image, style: Duotone, keep: FloatArray?): IntArray {
        if (style == Duotone.MONO) {
            return IntArray(TONES) { i -> mixPixel(style.dark, style.light, smoothstep(0.02f, 0.98f, i / (TONES - 1f))) }
        }
        val counts = FloatArray(TONES)
        var total = 0f
        // Every few pixels is plenty to find the range.
        val step = max(1, max(src.width, src.height) / 512)
        for (y in 0 until src.height step step) for (x in 0 until src.width step step) {
            val i = y * src.width + x
            val weight = 1f - (keep?.get(i) ?: 0f)
            counts[toneOf(src.pixels[i])] += weight
            total += weight
        }
        fun toneAt(q: Float): Float {
            var sum = 0f
            for (t in 0 until TONES) {
                sum += counts[t]
                if (sum >= total * q) return t / (TONES - 1f)
            }
            return 1f
        }
        // Limits on the stretch keep a flat or foggy photo from turning into noise.
        val lo = min(toneAt(0.02f), 0.35f)
        val hi = max(toneAt(0.98f), lo + 0.35f)
        val middle = ((toneAt(0.5f) - lo) / (hi - lo)).coerceIn(0.2f, 0.75f)
        // Brings the photo's middle tone to the halfway point between the inks.
        val gamma = ln(0.5f) / ln(middle)
        return IntArray(TONES) { i ->
            val even = clamp01((i / (TONES - 1f) - lo) / (hi - lo)).pow(gamma)
            // The S-curve spends less of the photo on the in-between blend.
            val t = lerp(even, smoothstep(0.1f, 0.9f, even), 0.8f)
            mixPixel(style.dark, style.light, t)
        }
    }

    private fun percentile(values: FloatArray, q: Float): Float {
        val sorted = values.copyOf()
        sorted.sort()
        return sorted[((sorted.size - 1) * q).roundToInt()]
    }
}
