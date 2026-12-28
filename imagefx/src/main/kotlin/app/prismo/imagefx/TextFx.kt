package app.prismo.imagefx

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

enum class TextStyle(val label: String) {
    NEON("Neon"),
    PLAIN("Plain"),
    OUTLINE("Outline"),
    GLITCH("Glitch"),
    LABEL("Label"),
}

enum class TextFont(val label: String) {
    BOLD("Bold"),
    CONDENSED("Condensed"),
    SERIF("Serif"),
    MONO("Mono"),
    SCRIPT("Script"),
}

/** A line or block of text on the photo. Positions are normalized to the finished (cropped) picture. */
data class TextLayer(
    val text: String,
    /** Centre of the text. */
    val x: Float = 0.5f,
    val y: Float = 0.5f,
    /** Letter size as a fraction of the picture's short edge. */
    val size: Float = 0.12f,
    /** Degrees clockwise. */
    val rotation: Float = 0f,
    val style: TextStyle = TextStyle.NEON,
    val font: TextFont = TextFont.BOLD,
    /** Packed ARGB. */
    val color: Int = 0xFFFF3DCB.toInt(),
) {
    /** Letter size in pixels on a [width] x [height] picture. */
    fun emPixels(width: Int, height: Int): Float = max(1f, size * min(width, height))
}

/**
 * The letters of one [TextLayer], turned and placed on the picture: [coverage] is
 * 0..1 per pixel of the patch, whose top-left corner sits at ([left], [top]).
 * [textWidth] and [textHeight] are the size of the text before turning it.
 */
class TextPatch(
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int,
    val coverage: FloatArray,
    val textWidth: Float,
    val textHeight: Float,
)

/** Draws letters. The app implements it with Android fonts, which this module can't reach. */
fun interface TextRasterizer {
    /** Null when there is nothing to draw. */
    fun rasterize(layer: TextLayer, width: Int, height: Int): TextPatch?
}

/** Styles for text on the photo. */
object TextFx {

    fun render(src: Image, layers: List<TextLayer>, rasterizer: TextRasterizer?): Image {
        if (rasterizer == null || layers.isEmpty()) return src
        var out: Image? = null
        for (layer in layers) {
            val patch = rasterizer.rasterize(layer, src.width, src.height) ?: continue
            val target = out ?: src.copy().also { out = it }
            draw(target, layer, patch)
        }
        return out ?: src
    }

    private fun draw(img: Image, layer: TextLayer, patch: TextPatch) {
        val em = layer.emPixels(img.width, img.height)
        val pad = (em * if (layer.style == TextStyle.NEON) 1.1f else 0.45f).roundToInt() + 2
        val w = patch.width + pad * 2
        val h = patch.height + pad * 2
        val left = patch.left - pad
        val top = patch.top - pad
        val cov = FloatArray(w * h)
        for (y in 0 until patch.height) {
            System.arraycopy(patch.coverage, y * patch.width, cov, (y + pad) * w + pad, patch.width)
        }
        val color = layer.color
        when (layer.style) {
            TextStyle.PLAIN -> {
                val shadow = soften(cov, w, h, em * 0.07f)
                val drop = (em * 0.035f).roundToInt()
                each(img, left, top, w, h) { i, x, y, p ->
                    val s = if (x >= drop && y >= drop) shadow[i - drop * w - drop] else 0f
                    mixPixel(mixPixel(p, BLACK, s * 0.55f), color, cov[i])
                }
            }
            TextStyle.NEON -> {
                val near = soften(cov, w, h, em * 0.07f)
                val far = soften(cov, w, h, em * 0.4f)
                val core = mixPixel(color, WHITE, 0.78f)
                each(img, left, top, w, h) { i, _, _, p ->
                    val glow = near[i] * 0.85f + far[i] * 0.95f
                    val lit = rgb(
                        screen(red(p), red(color) * glow),
                        screen(green(p), green(color) * glow),
                        screen(blue(p), blue(color) * glow),
                    )
                    mixPixel(lit, core, cov[i])
                }
            }
            TextStyle.OUTLINE -> {
                val wide = soften(cov, w, h, em * 0.05f)
                each(img, left, top, w, h) { i, _, _, p ->
                    mixPixel(p, color, smoothstep(0.06f, 0.35f, wide[i]) * (1f - cov[i]))
                }
            }
            TextStyle.GLITCH -> {
                val split = max(1, (em * 0.045f).roundToInt())
                val band = max(2, (em * 0.11f).roundToInt())
                fun at(x: Int, y: Int) = if (x in 0 until w) cov[y * w + x] else 0f
                each(img, left, top, w, h) { _, x, y, p ->
                    val b = y / band
                    // About a third of the bands are torn sideways.
                    val torn = if (hash01(b, 3, 71) < 0.34f) ((hash01(b, 9, 71) - 0.5f) * em * 0.4f).roundToInt() else 0
                    val sx = x - torn
                    val fringed = mixPixel(mixPixel(p, CYAN, at(sx + split, y) * 0.9f), RED, at(sx - split, y) * 0.9f)
                    mixPixel(fringed, color, at(sx, y))
                }
            }
            TextStyle.LABEL -> {
                val l = luma(red(color) / 255f, green(color) / 255f, blue(color) / 255f)
                val ink = if (l > 0.45f) rgb(12, 12, 16) else WHITE
                val rad = Math.toRadians(layer.rotation.toDouble())
                val c = cos(rad).toFloat()
                val s = sin(rad).toFloat()
                // Not the middle of the patch, which may be cut off at the edge of the picture.
                val cx = layer.x * img.width - left
                val cy = layer.y * img.height - top
                val hw = patch.textWidth / 2f + em * 0.28f
                val hh = patch.textHeight / 2f + em * 0.12f
                val corner = em * 0.14f
                each(img, left, top, w, h) { i, x, y, p ->
                    val dx = x + 0.5f - cx
                    val dy = y + 0.5f - cy
                    // Distance to a rounded rectangle, measured in the text's own direction.
                    val qx = abs(dx * c + dy * s) - hw + corner
                    val qy = abs(dy * c - dx * s) - hh + corner
                    val ox = max(qx, 0f)
                    val oy = max(qy, 0f)
                    val d = sqrt(ox * ox + oy * oy) + min(max(qx, qy), 0f) - corner
                    mixPixel(mixPixel(p, color, clamp01(0.5f - d)), ink, cov[i])
                }
            }
        }
    }

    /** Visits the part of the w x h area at (left, top) that lies on the image and replaces each pixel. */
    private inline fun each(
        img: Image, left: Int, top: Int, w: Int, h: Int,
        crossinline pixel: (i: Int, x: Int, y: Int, p: Int) -> Int,
    ) {
        val x0 = max(0, -left)
        val x1 = min(w, img.width - left)
        if (x0 >= x1) return
        Parallel.rows(w, h) { ya, yb ->
            for (y in max(ya, -top) until min(yb, img.height - top)) {
                val row = (top + y) * img.width + left
                for (x in x0 until x1) img.pixels[row + x] = pixel(y * w + x, x, y, img.pixels[row + x])
            }
        }
    }

    private fun soften(src: FloatArray, w: Int, h: Int, radius: Float): FloatArray {
        val r = max(1, (radius / 1.7f).roundToInt())
        return MaskRefine.boxMean(MaskRefine.boxMean(MaskRefine.boxMean(src, w, h, r), w, h, r), w, h, r)
    }

    private fun screen(a: Int, b: Float): Int = 255 - ((255 - a) * (255f - min(b, 255f)) / 255f).roundToInt()

    private val BLACK = rgb(0, 0, 0)
    private val WHITE = rgb(255, 255, 255)
    private val CYAN = rgb(0, 240, 255)
    private val RED = rgb(255, 20, 70)
}
