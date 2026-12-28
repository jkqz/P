package app.prismo.imagefx

import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/** A found person: where they are (normalized to the photo) and how sure the model is. */
data class PersonBox(val box: Box, val score: Float)

/**
 * Reads the raw output of an EfficientDet-Lite object detector. The model scores a
 * fixed grid of anchor boxes and says how to shift and stretch each one.
 */
object PersonDetection {

    /** Anchor boxes for an [inputSize] square input: centre y, centre x, height, width in input pixels. */
    fun anchors(inputSize: Int): FloatArray {
        val out = ArrayList<Float>()
        for (level in 3..7) {
            val stride = 1 shl level
            val cells = ceil(inputSize.toFloat() / stride).toInt()
            for (y in 0 until cells) for (x in 0 until cells) {
                for (octave in 0..2) for (aspect in ASPECTS) {
                    val size = ANCHOR_SCALE * stride * 2f.pow(octave / 3f)
                    out += (y + 0.5f) * stride
                    out += (x + 0.5f) * stride
                    out += size / sqrt(aspect)
                    out += size * sqrt(aspect)
                }
            }
        }
        return out.toFloatArray()
    }

    /**
     * People in the photo, most certain first. [scores] holds [classes] values per anchor,
     * of which the first is "person"; [offsets] holds four. The photo was fitted into the
     * top-left of the input, covering [usedWidth] x [usedHeight] input pixels.
     */
    fun decode(
        scores: FloatArray,
        classes: Int,
        offsets: FloatArray,
        anchors: FloatArray,
        usedWidth: Float,
        usedHeight: Float,
        minScore: Float = 0.35f,
    ): List<PersonBox> {
        val found = ArrayList<PersonBox>()
        for (i in 0 until anchors.size / 4) {
            val score = scores[i * classes]
            if (score <= minScore) continue
            val ah = anchors[i * 4 + 2]
            val aw = anchors[i * 4 + 3]
            val cy = offsets[i * 4] * ah + anchors[i * 4]
            val cx = offsets[i * 4 + 1] * aw + anchors[i * 4 + 1]
            val h = exp(offsets[i * 4 + 2]) * ah
            val w = exp(offsets[i * 4 + 3]) * aw
            val box = Box(
                clamp01((cx - w / 2) / usedWidth), clamp01((cy - h / 2) / usedHeight),
                clamp01((cx + w / 2) / usedWidth), clamp01((cy + h / 2) / usedHeight),
            )
            if (box.width > 0f && box.height > 0f) found += PersonBox(box, score)
        }
        found.sortByDescending { it.score }
        val kept = ArrayList<PersonBox>()
        for (p in found) if (kept.none { iou(it.box, p.box) > 0.55f }) kept += p
        return kept
    }

    private fun iou(a: Box, b: Box): Float {
        val w = min(a.right, b.right) - max(a.left, b.left)
        val h = min(a.bottom, b.bottom) - max(a.top, b.top)
        if (w <= 0f || h <= 0f) return 0f
        val both = w * h
        return both / (a.width * a.height + b.width * b.height - both)
    }

    private const val ANCHOR_SCALE = 3f

    /** Width over height. */
    private val ASPECTS = floatArrayOf(1f, 2f, 0.5f)
}

/**
 * Builds the person mask of a photo out of close-up masks, one per person. The
 * segmentation model sees only 256 x 256 pixels, so a person who fills a third of the
 * photo gets a blocky outline or is missed; cropped to that person, they fill the input.
 *
 * [photoWidth] x [photoHeight] is the photo the crops are cut from.
 */
class PeopleMask(private val photoWidth: Int, private val photoHeight: Int, maxEdge: Int = 1024) {

    private val scale = min(1f, maxEdge.toFloat() / max(photoWidth, photoHeight))
    private val w = max(1, (photoWidth * scale).toInt())
    private val h = max(1, (photoHeight * scale).toInt())
    private val sum = FloatArray(w * h)
    private val weight = FloatArray(w * h)
    private val strongest = FloatArray(w * h)

    /** Adds what the model saw in [crop] for the person in [person]; [mask] covers the crop. */
    fun add(person: Box, crop: PixelRect, mask: Mask) {
        // Mask cells whose centre falls inside the crop.
        val x0 = clampInt((crop.left * w.toFloat() / photoWidth).toInt(), 0, w - 1)
        val y0 = clampInt((crop.top * h.toFloat() / photoHeight).toInt(), 0, h - 1)
        val x1 = clampInt(ceil(crop.right * w.toFloat() / photoWidth).toInt(), x0 + 1, w)
        val y1 = clampInt(ceil(crop.bottom * h.toFloat() / photoHeight).toInt(), y0 + 1, h)
        val values = MaskRefine.resample(mask, x1 - x0, y1 - y0)
        // Trust the crop over the person's own box, fading out just past it: what lies
        // further out is someone or something else, and their own crop shows them better.
        val fade = max(4f * scale, FADE * max(person.width * w, person.height * h))
        for (y in y0 until y1) {
            val wy = clamp01(min(y + 0.5f - person.top * h, person.bottom * h - y - 0.5f) / fade + 1f)
            if (wy <= 0f) continue
            for (x in x0 until x1) {
                val k = wy * clamp01(min(x + 0.5f - person.left * w, person.right * w - x - 0.5f) / fade + 1f)
                if (k <= 0f) continue
                val i = y * w + x
                sum[i] += k * values[(y - y0) * (x1 - x0) + x - x0]
                weight[i] += k
                strongest[i] = max(strongest[i], k)
            }
        }
    }

    fun build(): Mask = Mask(w, h, FloatArray(w * h) { i ->
        if (weight[i] <= 0f) 0f else sum[i] / weight[i] * strongest[i]
    })

    companion object {
        private const val FADE = 0.10f
        private const val PADDING = 0.12f

        /** The part of the photo to show the model for [person]: a padded square, or as much of it as fits. */
        fun cropFor(person: Box, photoWidth: Int, photoHeight: Int): PixelRect {
            val side = max(person.width * photoWidth, person.height * photoHeight) * (1 + 2 * PADDING)
            return window(person.centerX * photoWidth, person.centerY * photoHeight, side, photoWidth, photoHeight)
        }

        /** Where the head of [person] should be: the top of their box, with room around it. */
        fun headCrop(person: Box, photoWidth: Int, photoHeight: Int): PixelRect {
            val pw = person.width * photoWidth
            val ph = person.height * photoHeight
            val side = max(min(pw, ph), ph * 0.4f) * 1.2f
            return window(person.centerX * photoWidth, person.top * photoHeight + side * 0.42f, side, photoWidth, photoHeight)
        }

        /** A rough body for a [face] that no person box covers. */
        fun bodyFor(face: Box) = Box(
            clamp01(face.centerX - face.width * 1.6f), clamp01(face.top - face.height * 0.6f),
            clamp01(face.centerX + face.width * 1.6f), clamp01(face.bottom + face.height * 3.5f),
        )

        private fun window(cx: Float, cy: Float, side: Float, photoWidth: Int, photoHeight: Int): PixelRect {
            val cw = clampInt(ceil(side).toInt(), 1, photoWidth)
            val ch = clampInt(ceil(side).toInt(), 1, photoHeight)
            return PixelRect(
                clampInt((cx - cw / 2f).toInt(), 0, photoWidth - cw),
                clampInt((cy - ch / 2f).toInt(), 0, photoHeight - ch),
                cw, ch,
            )
        }
    }
}
