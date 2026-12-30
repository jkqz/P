package app.prismo.imagefx

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Colour of the thin tracking boxes drawn around detected faces. */
enum class FaceTracking(val label: String, internal val color: Int) {
    OFF("Off", 0),
    WHITE("White", rgb(240, 244, 240)),
    GREEN("Green", rgb(90, 255, 130)),
    RED("Red", rgb(255, 60, 50)),
}

/** The security-camera overlay: a box and a made-up ID on every face, plus the camera's name and clock. */
object SurveillanceFx {

    private const val CAMERA = "CAM 04"

    /** Space between a box and its label, and around the label's text, in font pixels. */
    private const val PAD = 2

    /** Differs between photos but not between renders of one, so preview and export match. */
    fun seedFor(taken: StampDate?): Int = taken?.hashCode() ?: 0

    /** A made-up ID for the face at [index] in the photo with this [seed]. */
    internal fun idFor(index: Int, seed: Int): String {
        val letter = 'A' + (hash01(index, 11, seed) * 25.99f).toInt()
        val number = 1000 + (hash01(index, 12, seed) * 8999f).toInt()
        return "ID $letter-$number"
    }

    /** A made-up match score, 0.81 to 0.99. */
    private fun scoreFor(index: Int, seed: Int): String = "MATCH 0.${81 + (hash01(index, 13, seed) * 18.99f).toInt()}"

    /** Outline of the tracking box in pixels: a little wider than the face, and inside the picture. */
    internal fun boxFor(face: Box, w: Int, h: Int): PixelRect {
        val growX = face.width * 0.1f
        val growY = face.height * 0.1f
        val left = ((face.left - growX) * w).roundToInt().coerceIn(0, w - 1)
        val top = ((face.top - growY) * h).roundToInt().coerceIn(0, h - 1)
        val right = ((face.right + growX) * w).roundToInt().coerceIn(left + 1, w)
        val bottom = ((face.bottom + growY) * h).roundToInt().coerceIn(top + 1, h)
        return PixelRect(left, top, right - left, bottom - top)
    }

    /** [avoid] are areas that labels must stay clear of, such as the clock. */
    fun trackFaces(src: Image, faces: List<Box>, style: FaceTracking, seed: Int = 0, avoid: List<PixelRect> = emptyList()): Image {
        if (style == FaceTracking.OFF || faces.isEmpty()) return src
        val w = src.width
        val h = src.height
        val out = src.copy()
        val line = max(1, (src.longEdge * 0.0014f).roundToInt())
        val boxes = faces.map { boxFor(it, w, h) }
        for (box in boxes) drawBox(out, box, line, style.color)
        val taken = ArrayList(boxes + avoid)
        // The largest faces choose their label's place first.
        for (i in boxes.indices.sortedByDescending { boxes[it].width.toLong() * boxes[it].height }) {
            val (rect, lines, scale) = placeLabel(boxes[i], idFor(i, seed), scoreFor(i, seed), w, h, line, taken) ?: continue
            drawLabel(out, rect, lines, scale, style.color)
            taken += rect
        }
        return out
    }

    private fun drawBox(out: Image, box: PixelRect, line: Int, color: Int) {
        // A dark line inside the bright one keeps the box visible on a white wall.
        val inner = PixelRect(box.left + line, box.top + line, box.width - 2 * line, box.height - 2 * line)
        if (inner.width > 2 * line && inner.height > 2 * line) stroke(out, inner, line, rgb(0, 0, 0), 0.4f)
        stroke(out, box, line, color, 0.85f)
        // Heavier corners, like a tracker's lock-on marks.
        val arm = min(box.width, box.height) / 5
        val t = line * 2
        if (arm <= t) return
        for (x in intArrayOf(box.left, box.right - arm)) for (y in intArrayOf(box.top, box.bottom - t)) fill(out, x, y, arm, t, color, 1f)
        for (x in intArrayOf(box.left, box.right - t)) for (y in intArrayOf(box.top, box.bottom - arm)) fill(out, x, y, t, arm, color, 1f)
    }

    private data class Label(val rect: PixelRect, val lines: List<String>, val scale: Int)

    /**
     * The biggest label that fits beside [box] without covering another face or label.
     * In a crowd there may be no room at all; that face then keeps only its box.
     */
    private fun placeLabel(
        box: PixelRect, id: String, score: String, w: Int, h: Int, line: Int, taken: List<PixelRect>,
    ): Label? {
        val smallest = max(1, (max(w, h) * 0.0012f).roundToInt())
        val largest = max(smallest, (max(w, h) * 0.0032f).roundToInt())
        val wanted = (box.width / PixelFont.width(id).toFloat()).roundToInt().coerceIn(smallest, largest)
        val texts = listOf(listOf(id, score), listOf(id))
        for (scale in wanted downTo smallest) for (lines in texts) {
            // A score under a tiny face is only noise.
            if (lines.size > 1 && box.height < 24 * scale) continue
            val lw = (lines.maxOf { PixelFont.width(it) } + 2 * PAD) * scale
            val lh = (lines.size * (PixelFont.GLYPH_H + PAD) + PAD) * scale
            val gap = line * 2
            val alignedX = box.left.coerceIn(0, max(0, w - lw))
            val spots = listOf(
                PixelRect(alignedX, box.bottom + gap, lw, lh),
                PixelRect(alignedX, box.top - gap - lh, lw, lh),
                PixelRect(box.right + gap, box.top, lw, lh),
                PixelRect(box.left - gap - lw, box.top, lw, lh),
            )
            val free = spots.firstOrNull { s ->
                s.left >= 0 && s.top >= 0 && s.right <= w && s.bottom <= h && taken.none { overlaps(s, it) }
            }
            if (free != null) return Label(free, lines, scale)
        }
        return null
    }

    private fun overlaps(a: PixelRect, b: PixelRect) =
        a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom

    private fun drawLabel(out: Image, rect: PixelRect, lines: List<String>, scale: Int, color: Int) {
        fill(out, rect.left, rect.top, rect.width, rect.height, rgb(0, 0, 0), 0.6f)
        drawText(out, rect, lines, scale, color)
    }

    // ---- Camera clock ------------------------------------------------------------

    private fun clockLines(date: StampDate): List<String> {
        fun two(n: Int) = n.toString().padStart(2, '0')
        // Photos only tell us the minute, so the seconds are made up, but steady.
        val second = (hash01(date.day, date.hour * 60 + date.minute, 74) * 59.99f).toInt()
        return listOf(CAMERA, "${date.year}-${two(date.month)}-${two(date.day)} ${two(date.hour)}:${two(date.minute)}:${two(second)}")
    }

    private fun clockScale(w: Int, h: Int, lines: List<String>): Int {
        val fits = (w - 2 * clockInset(w, h)) / (lines.maxOf { PixelFont.width(it) } + 2 * PAD)
        return min((max(w, h) * 0.0034f).roundToInt(), fits).coerceAtLeast(1)
    }

    private fun clockInset(w: Int, h: Int) = (min(w, h) * 0.04f).roundToInt()

    /**
     * Where the clock goes: top left, or the next corner if a face is there. A viewfinder
     * already fills the top, so the clock then stays at the bottom, inside the brackets.
     */
    internal fun clockArea(w: Int, h: Int, date: StampDate, faces: List<Box>, inViewfinder: Boolean): PixelRect {
        val lines = clockLines(date)
        val scale = clockScale(w, h, lines)
        val inset = if (inViewfinder) (min(w, h) * 0.065f).roundToInt() else clockInset(w, h)
        val lw = (lines.maxOf { PixelFont.width(it) } + 2 * PAD) * scale
        val lh = (lines.size * (PixelFont.GLYPH_H + PAD) + PAD) * scale
        val bottom = listOf(PixelRect(inset, h - inset - lh, lw, lh), PixelRect(w - inset - lw, h - inset - lh, lw, lh))
        val top = listOf(PixelRect(inset, inset, lw, lh), PixelRect(w - inset - lw, inset, lw, lh))
        val boxes = faces.map { boxFor(it, w, h) }
        return (if (inViewfinder) bottom else top + bottom).minBy { corner -> boxes.sumOf { shared(corner, it) } }
    }

    private fun shared(a: PixelRect, b: PixelRect): Long =
        max(0, min(a.right, b.right) - max(a.left, b.left)).toLong() * max(0, min(a.bottom, b.bottom) - max(a.top, b.top))

    /** Camera name and clock on a dark strip, the way a security recorder prints them. */
    fun clock(src: Image, date: StampDate, faces: List<Box> = emptyList(), inViewfinder: Boolean = false): Image {
        val out = src.copy()
        val lines = clockLines(date)
        val area = clockArea(src.width, src.height, date, faces, inViewfinder)
        drawLabel(out, area, lines, clockScale(src.width, src.height, lines), rgb(240, 244, 240))
        return out
    }

    // ---- Drawing -------------------------------------------------------------------

    private fun drawText(out: Image, rect: PixelRect, lines: List<String>, scale: Int, color: Int) {
        val mask = FloatArray(rect.width * rect.height)
        lines.forEachIndexed { i, text ->
            PixelFont.draw(mask, rect.width, rect.height, text, PAD * scale, (PAD + i * (PixelFont.GLYPH_H + PAD)) * scale, scale)
        }
        for (y in max(0, rect.top) until min(out.height, rect.bottom)) for (x in max(0, rect.left) until min(out.width, rect.right)) {
            if (mask[(y - rect.top) * rect.width + x - rect.left] > 0f) out.pixels[y * out.width + x] = color
        }
    }

    private fun stroke(out: Image, r: PixelRect, t: Int, color: Int, opacity: Float) {
        fill(out, r.left, r.top, r.width, t, color, opacity)
        fill(out, r.left, r.bottom - t, r.width, t, color, opacity)
        fill(out, r.left, r.top + t, t, r.height - 2 * t, color, opacity)
        fill(out, r.right - t, r.top + t, t, r.height - 2 * t, color, opacity)
    }

    private fun fill(out: Image, x: Int, y: Int, w: Int, h: Int, color: Int, opacity: Float) {
        for (yy in max(0, y) until min(out.height, y + h)) for (xx in max(0, x) until min(out.width, x + w)) {
            val i = yy * out.width + xx
            out.pixels[i] = mixPixel(out.pixels[i], color, opacity)
        }
    }
}
