package app.prismo.imagefx

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * One brush stroke that corrects the person cutout. [points] holds x, y pairs
 * normalized to the uncropped photo, so strokes stay put when the crop changes.
 */
data class MaskStroke(
    val points: List<Float>,
    /** Brush radius as a fraction of the photo's long edge. */
    val radius: Float,
    /** True paints the person in (kept sharp), false paints them out. */
    val add: Boolean,
)

/** Applies hand-painted corrections on top of the detected person mask. */
object MaskBrush {

    /** Detected masks are about 256 px; paint on something finer so small strokes keep their shape. */
    private const val WORK_EDGE = 768

    fun apply(mask: Mask?, strokes: List<MaskStroke>, photoWidth: Int, photoHeight: Int): Mask? {
        if (strokes.isEmpty() || (mask == null && strokes.none { it.add })) return mask
        val scale = max(WORK_EDGE, max(mask?.width ?: 0, mask?.height ?: 0)).toFloat() / max(photoWidth, photoHeight)
        val w = max(1, (photoWidth * scale).roundToInt())
        val h = max(1, (photoHeight * scale).roundToInt())
        val values = mask?.let { MaskRefine.resample(it, w, h) } ?: FloatArray(w * h)
        for (stroke in strokes) paint(values, w, h, stroke)
        return Mask(w, h, values)
    }

    private fun paint(values: FloatArray, w: Int, h: Int, stroke: MaskStroke) {
        val r = max(1f, stroke.radius * max(w, h))
        val p = stroke.points
        val n = p.size / 2
        for (i in 0 until n) {
            // A single tap is a segment of length zero.
            val j = max(0, i - 1)
            if (i == 0 && n > 1) continue
            segment(values, w, h, p[j * 2] * w, p[j * 2 + 1] * h, p[i * 2] * w, p[i * 2 + 1] * h, r, stroke.add)
        }
    }

    private fun segment(
        values: FloatArray, w: Int, h: Int,
        ax: Float, ay: Float, bx: Float, by: Float, r: Float, add: Boolean,
    ) {
        val dx = bx - ax
        val dy = by - ay
        val len2 = dx * dx + dy * dy
        for (y in max(0, floor(min(ay, by) - r).toInt())..min(h - 1, ceil(max(ay, by) + r).toInt())) {
            for (x in max(0, floor(min(ax, bx) - r).toInt())..min(w - 1, ceil(max(ax, bx) + r).toInt())) {
                val px = x + 0.5f
                val py = y + 0.5f
                val t = if (len2 == 0f) 0f else clamp01(((px - ax) * dx + (py - ay) * dy) / len2)
                val ex = px - (ax + dx * t)
                val ey = py - (ay + dy * t)
                val cover = 1f - smoothstep(0.75f * r, r, sqrt(ex * ex + ey * ey))
                if (cover <= 0f) continue
                val i = y * w + x
                values[i] = if (add) max(values[i], cover) else min(values[i], 1f - cover)
            }
        }
    }
}
