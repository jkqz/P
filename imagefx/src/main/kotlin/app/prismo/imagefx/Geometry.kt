package app.prismo.imagefx

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Crop shapes offered in the editor. [ratio] is width / height; null means unconstrained. */
enum class AspectRatio(val label: String, val ratio: Float?) {
    FREE("Free", null),
    ORIGINAL("Original", null),
    SQUARE("1:1", 1f),
    PORTRAIT("4:5", 4f / 5f),
    STORY("9:16", 9f / 16f),
    WIDE("16:9", 16f / 9f),
    PHOTO("3:2", 3f / 2f),
    PHOTO_PORTRAIT("2:3", 2f / 3f),
}

/**
 * Crop, rotation and flip. Applied before every effect, so vignettes, bars and
 * flares sit in the final frame.
 *
 * The photo is first turned clockwise [quarterTurns] times and optionally mirrored,
 * giving the "frame". [straighten] then tilts the picture inside the frame by a
 * few degrees, zooming just enough that no empty corners show. [crop] is a
 * rectangle in normalized frame coordinates.
 */
data class Geometry(
    val quarterTurns: Int = 0,
    val flipH: Boolean = false,
    /** Degrees, -45..45. Positive tilts the picture clockwise. */
    val straighten: Float = 0f,
    val crop: Box = FULL,
    val aspect: AspectRatio = AspectRatio.FREE,
) {
    val isIdentity: Boolean
        get() = quarterTurns % 4 == 0 && !flipH && straighten == 0f && crop == FULL

    /** Size of the frame (turned photo) for a photo of [width] x [height]. */
    fun frameSize(width: Int, height: Int): Pair<Int, Int> =
        if (quarterTurns % 2 == 0) width to height else height to width

    /** Turns the photo 90 degrees clockwise, carrying the crop along with it. */
    fun rotatedClockwise(): Geometry = copy(
        quarterTurns = (quarterTurns + 1) % 4,
        crop = Box(1f - crop.bottom, crop.left, 1f - crop.top, crop.right),
        aspect = aspect.turned(),
    )

    fun rotatedCounterClockwise(): Geometry = copy(
        quarterTurns = (quarterTurns + 3) % 4,
        crop = Box(crop.top, 1f - crop.right, crop.bottom, 1f - crop.left),
        aspect = aspect.turned(),
    )

    /** Mirrors left to right. A tilt mirrors too, so the horizon stays level. */
    fun flipped(): Geometry = copy(
        flipH = !flipH,
        straighten = -straighten,
        crop = Box(1f - crop.right, crop.top, 1f - crop.left, crop.bottom),
    )

    /** Switches to [ratio] with the largest centred crop of that shape. */
    fun withAspect(ratio: AspectRatio, photoWidth: Int, photoHeight: Int): Geometry {
        val (fw, fh) = frameSize(photoWidth, photoHeight)
        val target = ratio.ratio
        val crop = if (target == null) FULL else CropMath.centered(target * fh / fw)
        return copy(aspect = ratio, crop = crop)
    }

    /**
     * Maps output pixels (of the cropped result) to source pixels, both in
     * continuous coordinates where pixel (x, y) covers [x, x+1) x [y, y+1).
     */
    fun outputToSource(srcWidth: Int, srcHeight: Int): Affine {
        val (fw, fh) = frameSize(srcWidth, srcHeight)
        val w = fw.toFloat()
        val h = fh.toFloat()
        // Source -> turned frame.
        var forward = when ((quarterTurns % 4 + 4) % 4) {
            1 -> Affine(0f, -1f, srcHeight.toFloat(), 1f, 0f, 0f)
            2 -> Affine(-1f, 0f, srcWidth.toFloat(), 0f, -1f, srcHeight.toFloat())
            3 -> Affine(0f, 1f, 0f, -1f, 0f, srcWidth.toFloat())
            else -> Affine.IDENTITY
        }
        if (flipH) forward = Affine(-1f, 0f, w, 0f, 1f, 0f) * forward
        if (straighten != 0f) {
            val rad = Math.toRadians(straighten.toDouble())
            val c = cos(rad).toFloat()
            val s = sin(rad).toFloat()
            val zoom = coverScale(w, h, straighten)
            val cx = w / 2f
            val cy = h / 2f
            // p' = zoom * R * (p - c) + c
            val rot = Affine(zoom * c, -zoom * s, 0f, zoom * s, zoom * c, 0f)
            forward = Affine.translate(cx, cy) * rot * Affine.translate(-cx, -cy) * forward
        }
        forward = Affine.translate(-crop.left * w, -crop.top * h) * forward
        return forward.inverse()
    }

    /** Size of the cropped output for a photo of [width] x [height]. */
    fun outputSize(width: Int, height: Int): Pair<Int, Int> {
        val (fw, fh) = frameSize(width, height)
        return max(1, (crop.width * fw).roundToInt()) to max(1, (crop.height * fh).roundToInt())
    }

    companion object {
        val FULL = Box(0f, 0f, 1f, 1f)

        /** How far a [w] x [h] picture tilted by [degrees] must be enlarged to still cover its frame. */
        fun coverScale(w: Float, h: Float, degrees: Float): Float {
            val rad = Math.toRadians(abs(degrees).toDouble())
            val c = cos(rad).toFloat()
            val s = sin(rad).toFloat()
            return max((w * c + h * s) / w, (w * s + h * c) / h)
        }
    }
}

private fun AspectRatio.turned(): AspectRatio = when (this) {
    AspectRatio.PORTRAIT -> AspectRatio.FREE
    AspectRatio.STORY -> AspectRatio.WIDE
    AspectRatio.WIDE -> AspectRatio.STORY
    AspectRatio.PHOTO -> AspectRatio.PHOTO_PORTRAIT
    AspectRatio.PHOTO_PORTRAIT -> AspectRatio.PHOTO
    else -> this
}

/** A 2D affine transform: x' = a*x + b*y + tx, y' = c*x + d*y + ty. */
data class Affine(val a: Float, val b: Float, val tx: Float, val c: Float, val d: Float, val ty: Float) {

    fun mapX(x: Float, y: Float): Float = a * x + b * y + tx
    fun mapY(x: Float, y: Float): Float = c * x + d * y + ty

    /** this after [other]: (this * other)(p) = this(other(p)). */
    operator fun times(other: Affine): Affine = Affine(
        a * other.a + b * other.c,
        a * other.b + b * other.d,
        a * other.tx + b * other.ty + tx,
        c * other.a + d * other.c,
        c * other.b + d * other.d,
        c * other.tx + d * other.ty + ty,
    )

    fun inverse(): Affine {
        val det = a * d - b * c
        require(abs(det) > 1e-12f) { "Transform cannot be inverted" }
        val ia = d / det
        val ib = -b / det
        val ic = -c / det
        val id = a / det
        return Affine(ia, ib, -(ia * tx + ib * ty), ic, id, -(ic * tx + id * ty))
    }

    companion object {
        val IDENTITY = Affine(1f, 0f, 0f, 0f, 1f, 0f)
        fun translate(x: Float, y: Float) = Affine(1f, 0f, x, 0f, 1f, y)
    }
}

/** Applies a [Geometry] to photos, masks and detected faces. */
object GeometryOps {

    /** Crops and turns [src] as [s] asks, then runs the effect stack on the result. */
    fun render(src: Image, s: EditSettings, analysis: Analysis, text: TextRasterizer? = null): Image {
        val g = s.geometry
        val corrected = s.corrected(analysis, src.width, src.height)
        return Renderer.render(apply(src, g), s, apply(corrected, g, src.width, src.height), text)
    }

    fun apply(src: Image, g: Geometry): Image {
        if (g.isIdentity) return src
        val (ow, oh) = g.outputSize(src.width, src.height)
        val m = g.outputToSource(src.width, src.height)
        val out = IntArray(ow * oh)
        for (y in 0 until oh) {
            val py = y + 0.5f
            for (x in 0 until ow) {
                val px = x + 0.5f
                out[y * ow + x] = Ops.sample(src, m.mapX(px, py) - 0.5f, m.mapY(px, py) - 0.5f)
            }
        }
        return Image(ow, oh, out)
    }

    /** Moves the analysis of a [srcWidth] x [srcHeight] photo into the geometry's output frame. */
    fun apply(analysis: Analysis, g: Geometry, srcWidth: Int, srcHeight: Int): Analysis {
        if (g.isIdentity) return analysis
        val (ow, oh) = g.outputSize(srcWidth, srcHeight)
        val toSource = g.outputToSource(srcWidth, srcHeight)
        val toOutput = toSource.inverse()
        fun move(boxes: List<Box>) = boxes.mapNotNull { mapBox(it, toOutput, srcWidth, srcHeight, ow, oh) }
        // Bands just outside the frame may still reach into it, so all are kept.
        fun moveEyes(eyes: List<EyeBand>) = eyes.map { band ->
            band.map { x, y ->
                val px = x * srcWidth
                val py = y * srcHeight
                toOutput.mapX(px, py) / ow to toOutput.mapY(px, py) / oh
            }
        }
        val mask = analysis.personMask?.let { transformMask(it, toSource, srcWidth, srcHeight, ow, oh) }
        return Analysis(
            faces = move(analysis.faces),
            personMask = mask,
            hiddenFaces = move(analysis.hiddenFaces),
            hiddenAreas = move(analysis.hiddenAreas),
            eyes = moveEyes(analysis.eyes),
            hiddenEyes = moveEyes(analysis.hiddenEyes),
        )
    }

    /** Where a box on the photo ends up in the cropped picture, or null when it is cropped away. */
    fun toOutput(box: Box, g: Geometry, srcWidth: Int, srcHeight: Int): Box? {
        val (ow, oh) = g.outputSize(srcWidth, srcHeight)
        return mapBox(box, g.outputToSource(srcWidth, srcHeight).inverse(), srcWidth, srcHeight, ow, oh)
    }

    /** The area of the photo under a box drawn on the cropped picture. */
    fun toSource(box: Box, g: Geometry, srcWidth: Int, srcHeight: Int): Box? {
        val (ow, oh) = g.outputSize(srcWidth, srcHeight)
        return mapBox(box, g.outputToSource(srcWidth, srcHeight), ow, oh, srcWidth, srcHeight)
    }

    /** Maps x, y pairs normalized to the cropped picture onto the photo. */
    fun toSource(points: List<Float>, g: Geometry, srcWidth: Int, srcHeight: Int): List<Float> {
        val (ow, oh) = g.outputSize(srcWidth, srcHeight)
        val m = g.outputToSource(srcWidth, srcHeight)
        return points.chunked(2).flatMap { (x, y) ->
            listOf(m.mapX(x * ow, y * oh) / srcWidth, m.mapY(x * ow, y * oh) / srcHeight)
        }
    }

    /** The upright box around [box] after the transform [m], or null when nothing of it is left in the frame. */
    private fun mapBox(box: Box, m: Affine, fromW: Int, fromH: Int, toW: Int, toH: Int): Box? {
        val xs = FloatArray(4)
        val ys = FloatArray(4)
        var i = 0
        for (fx in floatArrayOf(box.left, box.right)) for (fy in floatArrayOf(box.top, box.bottom)) {
            xs[i] = m.mapX(fx * fromW, fy * fromH) / toW
            ys[i] = m.mapY(fx * fromW, fy * fromH) / toH
            i++
        }
        val out = Box(clamp01(xs.min()), clamp01(ys.min()), clamp01(xs.max()), clamp01(ys.max()))
        return if (out.width > 0.002f && out.height > 0.002f) out else null
    }

    private fun transformMask(mask: Mask, toSource: Affine, srcW: Int, srcH: Int, outW: Int, outH: Int): Mask {
        // Keep the mask at roughly its own resolution.
        val scale = mask.width.toFloat() / srcW
        val mw = max(1, (outW * scale).roundToInt())
        val mh = max(1, (outH * scale).roundToInt())
        val sxScale = mask.width.toFloat() / srcW
        val syScale = mask.height.toFloat() / srcH
        val values = FloatArray(mw * mh)
        for (y in 0 until mh) {
            val oy = (y + 0.5f) * outH / mh
            for (x in 0 until mw) {
                val ox = (x + 0.5f) * outW / mw
                val sx = toSource.mapX(ox, oy) * sxScale - 0.5f
                val sy = toSource.mapY(ox, oy) * syScale - 0.5f
                values[y * mw + x] = sampleMask(mask, sx, sy)
            }
        }
        return Mask(mw, mh, values)
    }

    private fun sampleMask(m: Mask, x: Float, y: Float): Float {
        val fx = x.coerceIn(0f, (m.width - 1).toFloat())
        val fy = y.coerceIn(0f, (m.height - 1).toFloat())
        val x0 = fx.toInt()
        val y0 = fy.toInt()
        val x1 = min(x0 + 1, m.width - 1)
        val y1 = min(y0 + 1, m.height - 1)
        val tx = fx - x0
        val ty = fy - y0
        val v = m.values
        val top = lerp(v[y0 * m.width + x0], v[y0 * m.width + x1], tx)
        val bottom = lerp(v[y1 * m.width + x0], v[y1 * m.width + x1], tx)
        return lerp(top, bottom, ty)
    }
}

/** Crop rectangle editing, in normalized frame coordinates. */
object CropMath {

    const val MIN_SIZE = 0.1f

    enum class Corner { TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT }

    /**
     * Largest centred rectangle whose normalized width / height is [normRatio].
     * For a pixel ratio r on a frame of fw x fh, pass r * fh / fw.
     */
    fun centered(normRatio: Float): Box {
        var w = 1f
        var h = w / normRatio
        if (h > 1f) {
            h = 1f
            w = normRatio
        }
        val l = (1f - w) / 2f
        val t = (1f - h) / 2f
        return Box(l, t, l + w, t + h)
    }

    /** Slides the crop by (dx, dy), keeping it inside the frame. */
    fun move(rect: Box, dx: Float, dy: Float): Box {
        val ndx = dx.coerceIn(-rect.left, 1f - rect.right)
        val ndy = dy.coerceIn(-rect.top, 1f - rect.bottom)
        return Box(rect.left + ndx, rect.top + ndy, rect.right + ndx, rect.bottom + ndy)
    }

    /**
     * Drags [corner] by (dx, dy) while the opposite corner stays put. With a
     * [normRatio] the shape is kept, shrinking toward the anchor when needed.
     */
    fun resize(rect: Box, corner: Corner, dx: Float, dy: Float, normRatio: Float?): Box {
        val left = corner == Corner.TOP_LEFT || corner == Corner.BOTTOM_LEFT
        val top = corner == Corner.TOP_LEFT || corner == Corner.TOP_RIGHT
        val ax = if (left) rect.right else rect.left
        val ay = if (top) rect.bottom else rect.top
        val mx = (if (left) rect.left else rect.right) + dx
        val my = (if (top) rect.top else rect.bottom) + dy
        val maxW = if (left) ax else 1f - ax
        val maxH = if (top) ay else 1f - ay
        var w = (if (left) ax - mx else mx - ax).coerceIn(min(MIN_SIZE, maxW), maxW)
        var h = (if (top) ay - my else my - ay).coerceIn(min(MIN_SIZE, maxH), maxH)
        if (normRatio != null) {
            if (w / h > normRatio) w = h * normRatio else h = w / normRatio
        }
        val l = if (left) ax - w else ax
        val t = if (top) ay - h else ay
        return Box(l, t, l + w, t + h)
    }
}
