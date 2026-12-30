package app.prismo.imagefx

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * The individual effects. Each takes an image and returns a new one; sizes are
 * relative to the image so a preview and the full-size export look the same.
 */
object Effects {

    // ---- Privacy -----------------------------------------------------------

    /**
     * Hides each face, or only its eyes: [eyes] says where they are. [areas] are boxes the
     * user drew; they are covered edge to edge, since whatever is inside was picked on purpose.
     */
    fun facePrivacy(
        src: Image,
        faces: List<Box>,
        mode: FacePrivacy,
        strength: Float,
        areas: List<Box> = emptyList(),
        eyes: List<EyeBand> = faces.map { EyeBand.estimate(it) },
        eyeSize: Float = 0.5f,
        allFaces: List<Box> = faces,
        personMask: Mask? = null,
    ): Image {
        if (mode == FacePrivacy.OFF || (faces.isEmpty() && areas.isEmpty() && eyes.isEmpty())) return src
        if (mode.drawn) return FaceCovers.apply(src, mode, faces, eyes, areas, allFaces, personMask)
        val out = src.copy()
        for (area in areas) {
            val left = clampInt((area.left * src.width).toInt(), 0, src.width - 1)
            val top = clampInt((area.top * src.height).toInt(), 0, src.height - 1)
            val w = clampInt(ceil(area.right * src.width).toInt(), left + 1, src.width) - left
            val h = clampInt(ceil(area.bottom * src.height).toInt(), top + 1, src.height) - top
            when (mode) {
                FacePrivacy.PIXELATE -> pixelate(out, left, top, w, h, strength, round = false)
                // A round blur would leave the corners of the drawn box readable.
                FacePrivacy.BLUR, FacePrivacy.BLOCK, FacePrivacy.EYE_BLUR -> blurBlock(out, left, top, w, h, strength)
                FacePrivacy.SOLID, FacePrivacy.EYE_BAR -> fillBlock(out, left, top, w, h)
                else -> Unit
            }
        }
        if (mode.eyesOnly) {
            for (band in eyes) {
                if (mode == FacePrivacy.EYE_BAR) barOverEyes(out, band, eyeSize) else blurEyes(out, band, strength, eyeSize)
            }
            return out
        }
        for (face in faces) {
            // Detector boxes stop at the brow and chin; grow it to cover hair line and jaw.
            // The square styles have hard edges, so they need less spare room than the round blur.
            val square = mode == FacePrivacy.BLOCK || mode == FacePrivacy.SOLID
            val fw = face.width * src.width * if (square) 1.12f else 1.3f
            val fh = face.height * src.height * if (square) 1.2f else 1.45f
            val cx = face.centerX * src.width
            val cy = face.centerY * src.height - face.height * src.height * 0.08f
            val left = clampInt((cx - fw / 2).toInt(), 0, src.width - 1)
            val top = clampInt((cy - fh / 2).toInt(), 0, src.height - 1)
            val right = clampInt((cx + fw / 2).toInt(), left + 1, src.width)
            val bottom = clampInt((cy + fh / 2).toInt(), top + 1, src.height)
            val w = right - left
            val h = bottom - top
            when (mode) {
                FacePrivacy.PIXELATE -> pixelate(out, left, top, w, h, strength, round = true)
                FacePrivacy.BLUR -> blurEllipse(out, left, top, w, h, strength)
                FacePrivacy.BLOCK -> blurBlock(out, left, top, w, h, strength)
                FacePrivacy.SOLID -> fillBlock(out, left, top, w, h)
                else -> Unit
            }
        }
        return out
    }

    /**
     * A mosaic of clean, equal squares. With [round] it takes the oval shape of a head
     * instead of filling the whole rectangle.
     */
    private fun pixelate(img: Image, left: Int, top: Int, w: Int, h: Int, strength: Float, round: Boolean) {
        // Strength 0: 10 squares across, strength 1: 4 squares.
        val columns = 10f - 6f * strength
        val cell = max(2f, w / columns)
        // Centre the grid, so both sides end alike.
        val nx = max(1, ceil(w / cell - 0.01f).toInt())
        val ny = max(1, ceil(h / cell - 0.01f).toInt())
        val x0 = left + (w - nx * cell) / 2f
        val y0 = top + (h - ny * cell) / 2f
        for (j in 0 until ny) for (i in 0 until nx) {
            val xa = clampInt((x0 + i * cell).roundToInt(), left, left + w)
            val xb = clampInt((x0 + (i + 1) * cell).roundToInt(), left, left + w)
            val ya = clampInt((y0 + j * cell).roundToInt(), top, top + h)
            val yb = clampInt((y0 + (j + 1) * cell).roundToInt(), top, top + h)
            if (xb <= xa || yb <= ya) continue
            if (round) {
                val dx = (i + 0.5f - nx / 2f) / (nx / 2f)
                val dy = (j + 0.5f - ny / 2f) / (ny / 2f)
                if (dx * dx + dy * dy > 1.05f) continue
            }
            var r = 0L
            var g = 0L
            var b = 0L
            for (y in ya until yb) for (x in xa until xb) {
                val p = img.pixels[y * img.width + x]
                r += red(p); g += green(p); b += blue(p)
            }
            val n = (xb - xa).toLong() * (yb - ya)
            val color = rgb((r / n).toInt(), (g / n).toInt(), (b / n).toInt())
            for (y in ya until yb) img.pixels.fill(color, y * img.width + xa, y * img.width + xb)
        }
    }

    /** A frosted square with crisp edges. */
    private fun blurBlock(img: Image, left: Int, top: Int, w: Int, h: Int, strength: Float) {
        val region = Ops.crop(img, left, top, w, h)
        val soft = Ops.blur(region, max(w, h) * (0.16f + 0.3f * strength))
        for (y in 0 until h) {
            System.arraycopy(soft.pixels, y * w, img.pixels, (top + y) * img.width + left, w)
        }
    }

    private fun fillBlock(img: Image, left: Int, top: Int, w: Int, h: Int) {
        for (y in top until top + h) img.pixels.fill(rgb(0, 0, 0), y * img.width + left, y * img.width + left + w)
    }

    private fun blurEllipse(img: Image, left: Int, top: Int, w: Int, h: Int, strength: Float) {
        // Blur a margin around the face too, so the blur has real pixels at its edge.
        val margin = (max(w, h) * 0.3f).toInt()
        val l = max(0, left - margin)
        val t = max(0, top - margin)
        val r = min(img.width, left + w + margin)
        val b = min(img.height, top + h + margin)
        val region = Ops.crop(img, l, t, r - l, b - t)
        // Even the weakest setting has to make the face unrecognisable.
        val blurred = Ops.blur(region, w * (0.2f + 0.3f * strength))
        val cx = left + w / 2f
        val cy = top + h / 2f
        val rx = w / 2f
        val ry = h / 2f
        for (y in t until b) {
            for (x in l until r) {
                val dx = (x - cx) / rx
                val dy = (y - cy) / ry
                val d = sqrt(dx * dx + dy * dy)
                // Full blur over the face, then a long fade, so no outline shows around it.
                val weight = 1f - smoothstep(0.85f, 1.3f, d)
                if (weight <= 0f) continue
                val i = y * img.width + x
                img.pixels[i] = mixPixel(img.pixels[i], blurred[x - l, y - t], weight)
            }
        }
    }

    /** The classic black bar, tilted along with the head. */
    private fun barOverEyes(img: Image, band: EyeBand, size: Float) = overBand(img, band, size, fade = 0f) { _, _, i, inside ->
        img.pixels[i] = mixPixel(img.pixels[i], rgb(0, 0, 0), inside)
    }

    /** A soft-edged blur over both eyes that leaves the rest of the face alone. */
    private fun blurEyes(img: Image, band: EyeBand, strength: Float, size: Float) {
        val area = band.pixels(img.width, img.height, size)
        val radius = area.halfHeight * (0.9f + 1.1f * strength)
        val reach = area.halfLength + area.halfHeight + radius
        val l = clampInt(floor(area.cx - reach).toInt(), 0, img.width - 1)
        val t = clampInt(floor(area.cy - reach).toInt(), 0, img.height - 1)
        val r = clampInt(ceil(area.cx + reach).toInt(), l + 1, img.width)
        val b = clampInt(ceil(area.cy + reach).toInt(), t + 1, img.height)
        val blurred = Ops.blur(Ops.crop(img, l, t, r - l, b - t), radius)
        overBand(img, band, size, fade = 0.45f) { x, y, i, inside ->
            img.pixels[i] = mixPixel(img.pixels[i], blurred[x - l, y - t], inside)
        }
    }

    /**
     * Calls [paint] for each pixel on or near the band with how far it counts as inside, 0..1.
     * With a [fade] (in half heights) the corners are round and the edge fades out past the band.
     */
    private inline fun overBand(
        img: Image,
        band: EyeBand,
        size: Float,
        fade: Float,
        paint: (x: Int, y: Int, i: Int, inside: Float) -> Unit,
    ) {
        val a = band.pixels(img.width, img.height, size)
        val corner = if (fade > 0f) a.halfHeight else 0f
        val soft = max(1f, a.halfHeight * fade)
        val reachX = abs(a.ux) * a.halfLength + abs(a.uy) * a.halfHeight + soft + 1
        val reachY = abs(a.uy) * a.halfLength + abs(a.ux) * a.halfHeight + soft + 1
        for (y in max(0, floor(a.cy - reachY).toInt())..min(img.height - 1, ceil(a.cy + reachY).toInt())) {
            for (x in max(0, floor(a.cx - reachX).toInt())..min(img.width - 1, ceil(a.cx + reachX).toInt())) {
                val dx = x + 0.5f - a.cx
                val dy = y + 0.5f - a.cy
                // Distance to a rounded rectangle, negative inside.
                val qx = abs(dx * a.ux + dy * a.uy) - (a.halfLength - corner)
                val qy = abs(dy * a.ux - dx * a.uy) - (a.halfHeight - corner)
                val ox = max(qx, 0f)
                val oy = max(qy, 0f)
                val d = sqrt(ox * ox + oy * oy) + min(max(qx, qy), 0f) - corner
                val inside = if (fade > 0f) 1f - smoothstep(0f, soft, d) else clamp01(0.5f - d)
                if (inside > 0f) paint(x, y, y * img.width + x, inside)
            }
        }
    }

    // ---- Blur ----------------------------------------------------------------

    /**
     * Background blur. With a person mask the person stays sharp; without one the
     * whole frame is blurred. [mode] picks a round lens blur, a directional motion
     * blur along [angle] (0..1 = 0..180 degrees) or a zoom burst centred on the subject.
     */
    fun backgroundBlur(
        src: Image,
        amount: Float,
        personMask: Mask?,
        mode: BlurMode = BlurMode.LENS,
        angle: Float = 0f,
        faces: List<Box> = emptyList(),
    ): Image {
        if (amount <= 0f) return src
        val blur: (FloatArray?) -> Image = when (mode) {
            BlurMode.LENS -> { weight -> LensFx.disc(src, amount * src.longEdge * 0.035f, weight) }
            BlurMode.MOTION -> { weight -> LensFx.motion(src, amount * src.longEdge * 0.12f, angle, weight) }
            BlurMode.ZOOM -> {
                val (cx, cy) = subjectCenter(personMask, faces)
                val zoom: (FloatArray?) -> Image = { weight -> LensFx.zoom(src, amount * 0.22f, cx, cy, weight) }
                zoom
            }
        }
        if (personMask == null) return blur(null)
        // Person weight per pixel, with the outline snapped to hair and other fine edges.
        val m = MaskRefine.refine(src, personMask)
        // A plain blur would smear the person's colours outward and leave a halo around them once
        // they are pasted back sharp. So only pixels that are surely background go into the blur.
        val background = MaskRefine.resample(personMask, src.width, src.height)
        for (i in background.indices) background[i] = 1f - max(m[i], smoothstep(0.05f, 0.4f, background[i]))
        val blurred = blur(background)
        val out = Parallel.pixels(src.width, src.height) { i -> mixPixel(blurred.pixels[i], src.pixels[i], m[i]) }
        return Image(src.width, src.height, out)
    }

    /** Where the subject is: the first face, else the centre of the person mask, else the frame centre. */
    internal fun subjectCenter(mask: Mask?, faces: List<Box>): Pair<Float, Float> {
        faces.firstOrNull()?.let { return it.centerX to it.centerY }
        if (mask != null) {
            var sx = 0.0
            var sy = 0.0
            var sw = 0.0
            for (i in mask.values.indices) {
                val v = mask.values[i]
                if (v > 0.5f) {
                    sx += (i % mask.width) * v.toDouble()
                    sy += (i / mask.width) * v.toDouble()
                    sw += v
                }
            }
            if (sw > 0) return (sx / sw / mask.width).toFloat() to (sy / sw / mask.height).toFloat()
        }
        return 0.5f to 0.5f
    }

    /** Soft diffusion glow over the whole frame, like a Pro-Mist filter. */
    fun haze(src: Image, amount: Float): Image {
        if (amount <= 0f) return src
        val soft = Ops.blur(src, src.longEdge * 0.012f)
        val out = Parallel.pixels(src.width, src.height) { i ->
            val a = src.pixels[i]
            val s = soft.pixels[i]
            val screen = rgb(screen(red(a), red(s)), screen(green(a), green(s)), screen(blue(a), blue(s)))
            mixPixel(mixPixel(a, screen, amount * 0.55f), s, amount * 0.3f)
        }
        return Image(src.width, src.height, out)
    }

    // ---- Colour ------------------------------------------------------------

    fun grade(src: Image, look: Look, strength: Float): Image {
        if (look == Look.NONE || strength <= 0f) return src
        val lut = Lut3D.of(look)
        val out = IntArray(src.pixels.size)
        Parallel.rows(src.width, src.height) { y0, y1 ->
            val tmp = FloatArray(3)
            for (i in y0 * src.width until y1 * src.width) {
                val p = src.pixels[i]
                lut.map(p, tmp)
                val graded = rgb((tmp[0] * 255f).roundToInt(), (tmp[1] * 255f).roundToInt(), (tmp[2] * 255f).roundToInt())
                out[i] = mixPixel(p, graded, strength)
            }
        }
        return Image(src.width, src.height, out)
    }

    // ---- Light -------------------------------------------------------------

    /** Neon bloom: bright areas bleed their own colour into the surroundings. */
    fun glow(src: Image, amount: Float): Image {
        if (amount <= 0f) return src
        val bright = Parallel.pixels(src.width, src.height) { i ->
            val p = src.pixels[i]
            val l = luma(red(p) / 255f, green(p) / 255f, blue(p) / 255f)
            val k = smoothstep(0.55f, 0.95f, l)
            rgb((red(p) * k).toInt(), (green(p) * k).toInt(), (blue(p) * k).toInt())
        }
        val brightImg = Image(src.width, src.height, bright)
        val near = Ops.blur(brightImg, src.longEdge * 0.012f)
        val far = Ops.blur(brightImg, src.longEdge * 0.05f)
        val gain = amount * 1.4f
        val out = Parallel.pixels(src.width, src.height) { i ->
            val p = src.pixels[i]
            val n = near.pixels[i]
            val f = far.pixels[i]
            rgb(
                screen(red(p), ((red(n) + red(f)) * gain).toInt()),
                screen(green(p), ((green(n) + green(f)) * gain).toInt()),
                screen(blue(p), ((blue(n) + blue(f)) * gain).toInt()),
            )
        }
        return Image(src.width, src.height, out)
    }

    /** Lens-style RGB fringing that grows toward the corners. */
    fun chromaticAberration(src: Image, amount: Float): Image {
        if (amount <= 0f) return src
        val w = src.width
        val h = src.height
        val cx = (w - 1) / 2f
        val cy = (h - 1) / 2f
        val k = amount * 0.012f
        val out = IntArray(w * h)
        Parallel.rows(w, h) { y0, y1 -> for (y in y0 until y1) {
            val dy = y - cy
            for (x in 0 until w) {
                val dx = x - cx
                val rx = clampInt((cx + dx * (1f + k)).roundToInt(), 0, w - 1)
                val ry = clampInt((cy + dy * (1f + k)).roundToInt(), 0, h - 1)
                val bx = clampInt((cx + dx * (1f - k)).roundToInt(), 0, w - 1)
                val by = clampInt((cy + dy * (1f - k)).roundToInt(), 0, h - 1)
                out[y * w + x] = rgb(
                    red(src.pixels[ry * w + rx]),
                    green(src.pixels[y * w + x]),
                    blue(src.pixels[by * w + bx]),
                )
            }
        } }
        return Image(w, h, out)
    }

    // ---- Texture -----------------------------------------------------------

    /** Film grain, strongest in the midtones, sized to the image so it reads the same at any resolution. */
    fun grain(src: Image, amount: Float, seed: Int = 7): Image {
        if (amount <= 0f) return src
        val cell = max(1, (src.longEdge / 1400f).roundToInt())
        val amp = amount * 70f
        val out = IntArray(src.pixels.size)
        Parallel.rows(src.width, src.height) { y0, y1 -> for (y in y0 until y1) {
            for (x in 0 until src.width) {
                val i = y * src.width + x
                val p = src.pixels[i]
                val l = luma(red(p) / 255f, green(p) / 255f, blue(p) / 255f)
                val weight = 0.55f + 0.45f * (1f - abs(2f * l - 1f))
                val cx = x / cell
                val cy = y / cell
                // Sum of two uniforms ≈ triangular noise, softer than pure white noise.
                val n = (hash01(cx, cy, seed) + hash01(cx, cy, seed + 101) - 1f) * amp * weight
                val d = n.roundToInt()
                out[i] = rgb(red(p) + d, green(p) + d, blue(p) + d)
            }
        } }
        return Image(src.width, src.height, out)
    }

    /** Dust specks and thin vertical scratches, like a worn print. */
    fun dust(src: Image, amount: Float, seed: Int = 11): Image {
        if (amount <= 0f) return src
        val out = src.copy()
        val rnd = Random(seed)
        val scale = src.longEdge / 1500f
        val specks = (amount * 260).toInt()
        repeat(specks) {
            val x = rnd.nextFloat() * src.width
            val y = rnd.nextFloat() * src.height
            val radius = (0.6f + rnd.nextFloat() * 2.2f) * max(scale, 0.5f)
            val light = rnd.nextFloat() < 0.65f
            val opacity = 0.35f + rnd.nextFloat() * 0.5f
            stamp(out, x, y, radius, if (light) rgb(235, 232, 220) else rgb(12, 12, 12), opacity)
        }
        val scratches = (amount * 6).roundToInt()
        repeat(scratches) {
            var x = rnd.nextFloat() * src.width
            val y0 = (rnd.nextFloat() * src.height * 0.5f).toInt()
            val y1 = min(src.height, y0 + (src.height * (0.3f + rnd.nextFloat() * 0.7f)).toInt())
            val opacity = 0.12f + rnd.nextFloat() * 0.2f
            for (y in y0 until y1) {
                x += (rnd.nextFloat() - 0.5f) * 0.6f
                val xi = x.toInt()
                if (xi in 0 until src.width) {
                    val i = y * src.width + xi
                    out.pixels[i] = mixPixel(out.pixels[i], rgb(240, 240, 230), opacity)
                }
            }
        }
        return out
    }

    private fun stamp(img: Image, cx: Float, cy: Float, radius: Float, color: Int, opacity: Float) {
        val r = radius.toInt() + 1
        for (y in (cy.toInt() - r)..(cy.toInt() + r)) {
            if (y !in 0 until img.height) continue
            for (x in (cx.toInt() - r)..(cx.toInt() + r)) {
                if (x !in 0 until img.width) continue
                val d = sqrt((x - cx) * (x - cx) + (y - cy) * (y - cy))
                val a = (1f - smoothstep(radius * 0.5f, radius, d)) * opacity
                if (a > 0f) {
                    val i = y * img.width + x
                    img.pixels[i] = mixPixel(img.pixels[i], color, a)
                }
            }
        }
    }

    fun vignette(src: Image, amount: Float): Image {
        if (amount <= 0f) return src
        val cx = src.width / 2f
        val cy = src.height / 2f
        val out = IntArray(src.pixels.size)
        Parallel.rows(src.width, src.height) { y0, y1 -> for (y in y0 until y1) {
            val dy = (y - cy) / cy
            for (x in 0 until src.width) {
                val dx = (x - cx) / cx
                val d = sqrt(dx * dx + dy * dy) / 1.4142f
                val f = 1f - amount * 0.85f * smoothstep(0.3f, 1.0f, d)
                val p = src.pixels[y * src.width + x]
                out[y * src.width + x] = rgb((red(p) * f).toInt(), (green(p) * f).toInt(), (blue(p) * f).toInt())
            }
        } }
        return Image(src.width, src.height, out)
    }

    /** CRT-style horizontal scanlines. */
    fun scanlines(src: Image, amount: Float): Image {
        if (amount <= 0f) return src
        val period = max(2, (src.longEdge / 360f).roundToInt())
        val dark = 1f - amount * 0.4f
        val out = src.copy()
        for (y in 0 until src.height) {
            if (y % period >= period / 2) continue
            val row = y * src.width
            for (x in 0 until src.width) {
                val p = out.pixels[row + x]
                out.pixels[row + x] = rgb((red(p) * dark).toInt(), (green(p) * dark).toInt(), (blue(p) * dark).toInt())
            }
        }
        return out
    }

    /**
     * Black cinema bars. Landscape photos are matted to 2.39:1; portrait photos
     * get fixed bars so the subject keeps most of the frame.
     */
    fun letterbox(src: Image): Image {
        val bar = if (src.width >= src.height) {
            max(0, ((src.height - src.width / 2.39f) / 2f).roundToInt())
        } else {
            (src.height * 0.07f).roundToInt()
        }
        if (bar <= 0) return src
        val out = src.copy()
        val black = rgb(0, 0, 0)
        out.pixels.fill(black, 0, bar * src.width)
        out.pixels.fill(black, (src.height - bar) * src.width, src.pixels.size)
        return out
    }

    private fun screen(a: Int, b: Int): Int {
        val bb = clampInt(b, 0, 255)
        return 255 - ((255 - a) * (255 - bb)) / 255
    }
}
