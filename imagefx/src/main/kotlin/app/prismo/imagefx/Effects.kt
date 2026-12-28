package app.prismo.imagefx

import kotlin.math.abs
import kotlin.math.ceil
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
     * Hides each face. [areas] are boxes the user drew; they are covered edge to edge,
     * since whatever is inside was picked on purpose.
     */
    fun facePrivacy(
        src: Image,
        faces: List<Box>,
        mode: FacePrivacy,
        strength: Float,
        areas: List<Box> = emptyList(),
    ): Image {
        if (mode == FacePrivacy.OFF || (faces.isEmpty() && areas.isEmpty())) return src
        val out = src.copy()
        for (area in areas) {
            val left = clampInt((area.left * src.width).toInt(), 0, src.width - 1)
            val top = clampInt((area.top * src.height).toInt(), 0, src.height - 1)
            val w = clampInt(ceil(area.right * src.width).toInt(), left + 1, src.width) - left
            val h = clampInt(ceil(area.bottom * src.height).toInt(), top + 1, src.height) - top
            when (mode) {
                FacePrivacy.PIXELATE -> pixelateRegion(out, left, top, w, h, strength)
                // A round blur would leave the corners of the drawn box readable.
                FacePrivacy.BLUR, FacePrivacy.BLOCK -> blurBlock(out, left, top, w, h, strength)
                FacePrivacy.SOLID -> fillBlock(out, left, top, w, h)
                FacePrivacy.OFF -> Unit
            }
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
                FacePrivacy.PIXELATE -> pixelateRegion(out, left, top, w, h, strength)
                FacePrivacy.BLUR -> blurEllipse(out, left, top, w, h, strength)
                FacePrivacy.BLOCK -> blurBlock(out, left, top, w, h, strength)
                FacePrivacy.SOLID -> fillBlock(out, left, top, w, h)
                FacePrivacy.OFF -> Unit
            }
        }
        return out
    }

    private fun pixelateRegion(img: Image, left: Int, top: Int, w: Int, h: Int, strength: Float) {
        // Strength 0 → blocks of 1/14 face width, strength 1 → 1/4 face width.
        val block = max(2, (w / (14f - 10f * strength)).roundToInt())
        val region = Ops.crop(img, left, top, w, h)
        val small = Ops.downsample(region, block)
        // Nearest-neighbour upscale for the mosaic, then soften the block edges slightly.
        val mosaic = Image(w, h, IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            small[min(x / block, small.width - 1), min(y / block, small.height - 1)]
        })
        val soft = Ops.blur(mosaic, block * 0.5f)
        for (y in 0 until h) {
            System.arraycopy(soft.pixels, y * w, img.pixels, (top + y) * img.width + left, w)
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
        val margin = (max(w, h) * 0.25f).toInt()
        val l = max(0, left - margin)
        val t = max(0, top - margin)
        val r = min(img.width, left + w + margin)
        val b = min(img.height, top + h + margin)
        val region = Ops.crop(img, l, t, r - l, b - t)
        val blurred = Ops.blur(region, w * (0.12f + 0.3f * strength))
        val cx = left + w / 2f
        val cy = top + h / 2f
        val rx = w / 2f
        val ry = h / 2f
        for (y in t until b) {
            for (x in l until r) {
                val dx = (x - cx) / rx
                val dy = (y - cy) / ry
                val d = sqrt(dx * dx + dy * dy)
                val weight = 1f - smoothstep(0.85f, 1.15f, d)
                if (weight <= 0f) continue
                val i = y * img.width + x
                img.pixels[i] = mixPixel(img.pixels[i], blurred[x - l, y - t], weight)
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
        val blur: (Image) -> Image = when (mode) {
            BlurMode.LENS -> { img -> Ops.blur(img, amount * src.longEdge * 0.035f) }
            BlurMode.MOTION -> { img -> MotionFx.motionBlur(img, amount * src.longEdge * 0.12f, angle) }
            BlurMode.ZOOM -> {
                val (cx, cy) = subjectCenter(personMask, faces)
                val zoom: (Image) -> Image = { img -> MotionFx.zoomBlur(img, amount * 0.22f, cx, cy) }
                zoom
            }
        }
        if (personMask == null) return blur(src)
        // Person weight per pixel, with the outline snapped to hair and other fine edges.
        val m = MaskRefine.refine(src, personMask)
        // Anything that might be the person stays out of the blur, or their colour would glow around them.
        val maybePerson = MaskRefine.resample(personMask, src.width, src.height)
        for (i in maybePerson.indices) maybePerson[i] = max(m[i], smoothstep(0.05f, 0.4f, maybePerson[i]))
        val blurred = blurBehind(src, maybePerson, blur)
        val out = Parallel.pixels(src.width, src.height) { i -> mixPixel(blurred.pixels[i], src.pixels[i], m[i]) }
        return Image(src.width, src.height, out)
    }

    /**
     * Blurs only the background. A plain blur smears the person's colours outward,
     * which leaves a glowing halo around them once they are pasted back sharp;
     * here each blurred pixel averages background pixels only (a normalized,
     * mask-weighted blur), so the area right behind the person stays background-coloured.
     */
    internal fun blurBehind(src: Image, personWeight: FloatArray, blur: (Image) -> Image): Image {
        // Background-weighted colours and the weights themselves, blurred the same way.
        val weighted = Parallel.pixels(src.width, src.height) { i ->
            val k = 1f - personWeight[i]
            val p = src.pixels[i]
            rgb((red(p) * k).roundToInt(), (green(p) * k).roundToInt(), (blue(p) * k).roundToInt())
        }
        val weights = Parallel.pixels(src.width, src.height) { i ->
            val v = ((1f - personWeight[i]) * 255f).roundToInt()
            rgb(v, v, v)
        }
        val bc = blur(Image(src.width, src.height, weighted))
        val bw = blur(Image(src.width, src.height, weights))
        val out = Parallel.pixels(src.width, src.height) { i ->
            val wsum = green(bw.pixels[i])
            if (wsum < 3) {
                // Deep inside the person: no background nearby, and the person covers this pixel anyway.
                src.pixels[i]
            } else {
                val c = bc.pixels[i]
                rgb(red(c) * 255 / wsum, green(c) * 255 / wsum, blue(c) * 255 / wsum)
            }
        }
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
