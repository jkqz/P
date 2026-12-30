package app.prismo.imagefx

import java.util.PriorityQueue
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Covers that replace a face with something drawn: censor tape, TV static, a barcode
 * label, or the whole person as a black shape. They are opaque and use nothing of what is
 * underneath, so the face can't be recovered from them.
 */
internal object FaceCovers {

    /** [allFaces] also holds the faces left visible, which a silhouette must not swallow. */
    fun apply(
        src: Image,
        mode: FacePrivacy,
        faces: List<Box>,
        eyes: List<EyeBand>,
        areas: List<Box>,
        allFaces: List<Box>,
        personMask: Mask?,
    ): Image {
        val out = src.copy()
        if (mode == FacePrivacy.SILHOUETTE) {
            silhouette(out, faces, allFaces, personMask)
            for (area in areas) paint(out, areaRect(src, area)) { _, _ -> BLACK }
            return out
        }
        for ((i, area) in areas.withIndex()) cover(out, mode, areaRect(src, area), 100 + i)
        // A TV picture is always level; the other covers lean with the head.
        val lean = if (mode == FacePrivacy.STATIC) emptyList() else eyes
        for (face in faces) cover(out, mode, headRect(src, face, lean), allFaces.indexOf(face))
        return out
    }

    // ---- Where a cover goes ------------------------------------------------

    /**
     * A rectangle turned to point along ([ux], [uy]), [hu] by [hv] in half sizes.
     * With [clip] nothing may be drawn outside it; loose covers may stick out a little.
     */
    private class Rect(
        val cx: Float, val cy: Float, val ux: Float, val uy: Float,
        val hu: Float, val hv: Float, val clip: Boolean,
    )

    private fun areaRect(img: Image, area: Box): Rect {
        // Whole pixels, so the edge of the box is covered fully too.
        val l = floor(area.left * img.width)
        val t = floor(area.top * img.height)
        val r = max(l + 1f, ceil(area.right * img.width))
        val b = max(t + 1f, ceil(area.bottom * img.height))
        return Rect((l + r) / 2, (t + b) / 2, 1f, 0f, (r - l) / 2, (b - t) / 2, clip = true)
    }

    /** The head around [face], tilted like its eyes. [grow] adds room for the hairline and jaw. */
    private fun headRect(img: Image, face: Box, eyes: List<EyeBand>, growX: Float = 1.15f, growY: Float = 1.25f): Rect {
        val (ux, uy) = tilt(img, face, eyes)
        val rx = face.width * img.width / 2 * growX
        val ry = face.height * img.height / 2 * growY
        // The box is upright even when the head is not: take the size its oval has along the tilt.
        val hu = sqrt(rx * ux * rx * ux + ry * uy * ry * uy)
        val hv = sqrt(rx * uy * rx * uy + ry * ux * ry * ux)
        val lift = face.height * img.height * (growY - 1f) * 0.35f
        return Rect(face.centerX * img.width, face.centerY * img.height - lift, ux, uy, max(1f, hu), max(1f, hv), clip = false)
    }

    /** Direction of the eye line, always left to right so text on a cover stays readable. */
    private fun tilt(img: Image, face: Box, eyes: List<EyeBand>): Pair<Float, Float> {
        // Eyes and faces are not matched by index: a crop can drop a face but keeps every band.
        val band = eyes.filter {
            abs(it.centerX - face.centerX) < face.width * 0.6f && abs(it.centerY - face.centerY) < face.height * 0.6f
        }.minByOrNull {
            abs(it.centerX - face.centerX) / face.width + abs(it.centerY - face.centerY) / face.height
        } ?: return 1f to 0f
        val p = band.pixels(img.width, img.height)
        return if (p.ux < 0f) -p.ux to -p.uy else p.ux to p.uy
    }

    // ---- Drawing -----------------------------------------------------------

    private fun cover(img: Image, mode: FacePrivacy, rect: Rect, seed: Int) = when (mode) {
        FacePrivacy.TAPE -> tape(img, rect, seed)
        FacePrivacy.STATIC -> static(img, rect, seed)
        FacePrivacy.BARCODE -> barcode(img, rect, seed)
        else -> Unit
    }

    /**
     * Draws [color] over the image. It gets the position relative to the centre of [r],
     * along and across it, in pixels, and returns 0 where nothing is drawn. [spare] is how
     * far a loose cover may stick out, as a share of its size.
     */
    private fun paint(img: Image, r: Rect, spare: Float = 0f, color: (u: Float, v: Float) -> Int) {
        val hu = r.hu * (1 + spare)
        val hv = r.hv * (1 + spare)
        val reachX = abs(r.ux) * hu + abs(r.uy) * hv
        val reachY = abs(r.uy) * hu + abs(r.ux) * hv
        val x0 = max(0, floor(r.cx - reachX).toInt())
        val x1 = min(img.width, ceil(r.cx + reachX).toInt())
        val y0 = max(0, floor(r.cy - reachY).toInt())
        val y1 = min(img.height, ceil(r.cy + reachY).toInt())
        if (x1 <= x0 || y1 <= y0) return
        // Several samples per pixel keep tilted edges and small print smooth.
        val n = if (max(r.hu, r.hv) < 150f) 4 else 2
        Parallel.ranges(y1 - y0, (x1 - x0) * n * n) { a, b ->
            for (y in y0 + a until y0 + b) for (x in x0 until x1) {
                var red = 0
                var green = 0
                var blue = 0
                var hits = 0
                for (j in 0 until n) for (i in 0 until n) {
                    val dx = x + (i + 0.5f) / n - r.cx
                    val dy = y + (j + 0.5f) / n - r.cy
                    val u = dx * r.ux + dy * r.uy
                    val v = dy * r.ux - dx * r.uy
                    if (abs(u) > hu || abs(v) > hv) continue
                    val c = color(u, v)
                    if (c == 0) continue
                    red += red(c); green += green(c); blue += blue(c)
                    hits++
                }
                if (hits == 0) continue
                val i = y * img.width + x
                img.pixels[i] = mixPixel(img.pixels[i], rgb(red / hits, green / hits, blue / hits), hits / (n * n).toFloat())
            }
        }
    }

    /** One strip of tape: where it runs, and how it is printed. */
    private class Strip(
        val v: Float, val cos: Float, val sin: Float, val halfLength: Float, val halfHeight: Float,
        val yellow: Boolean, val shift: Float,
    )

    /** Strips of printed tape stuck across the face, a little crooked, over plain black tape. */
    private fun tape(img: Image, r: Rect, seed: Int) {
        // Strips are about a third as high as the cover is wide, however tall that is.
        val count = max(1, (r.hv / r.hu * 3.2f).roundToInt()).coerceAtMost(40)
        val pitch = 2 * r.hv / count
        val strips = List(count) { i ->
            val lean = (hash01(i, 1, seed) - 0.5f) * 0.2f
            Strip(
                v = -r.hv + pitch * (i + 0.5f),
                cos = cos(lean), sin = sin(lean),
                halfLength = r.hu * (1.1f + 0.16f * hash01(i, 2, seed)),
                halfHeight = pitch * 0.5f,
                yellow = i % 2 == (count / 2) % 2,
                shift = hash01(i, 3, seed),
            )
        }.sortedBy { it.yellow }
        val textWidth = PixelFont.width(TAPE_TEXT) + 7f
        paint(img, r, if (r.clip) 0f else 0.35f) { u, v ->
            // The black tape underneath covers everything by itself; the strips are only for looks.
            var color = if (abs(u) <= r.hu && abs(v) <= r.hv) rgb(16, 16, 18) else 0
            for (s in strips) {
                val a = u * s.cos + (v - s.v) * s.sin
                val b = (v - s.v) * s.cos - u * s.sin
                if (abs(b) > s.halfHeight) continue
                // Torn ends: each tooth stops somewhere else.
                val tooth = hash01(floor(b / s.halfHeight * 5f).toInt(), if (a < 0) 5 else 6, seed) * 0.07f * r.hu
                if (!r.clip && abs(a) > s.halfLength - tooth) continue
                val dot = s.halfHeight * 2f / 13f
                val column = floor(a / dot + s.shift * textWidth).toInt().mod(textWidth.toInt())
                val ink = PixelFont.covers(TAPE_TEXT, column, floor(b / dot + 3.5f).toInt())
                // A darker rim, so neighbouring strips read as separate pieces.
                val rim = abs(b) > s.halfHeight * 0.93f
                color = when {
                    s.yellow -> if (ink) rgb(18, 17, 14) else if (rim) rgb(176, 138, 10) else rgb(240, 196, 25)
                    else -> if (ink) rgb(232, 230, 222) else if (rim) rgb(6, 6, 7) else rgb(26, 26, 29)
                }
            }
            color
        }
    }

    /** An untuned TV: black and white noise with rolling bands, its rows torn sideways. */
    private fun static(img: Image, r: Rect, seed: Int) {
        val cell = max(1f, max(r.hu, r.hv) / 34f)
        paint(img, r, if (r.clip) 0f else 0.25f) { u, v ->
            val row = floor((v + r.hv) / cell).toInt()
            val tear = if (r.clip) 0f else {
                val block = row / 3
                val far = hash01(block, if (u < 0) 11 else 12, seed)
                r.hu * (0.05f * hash01(row, if (u < 0) 13 else 14, seed) + if (far > 0.75f) 0.18f * (far - 0.5f) * 2 else 0f)
            }
            if (abs(v) > r.hv || abs(u) > r.hu + tear) 0 else {
                // Dots are wider than high, as on a tube.
                val column = floor((u + r.hu) / (cell * 1.6f) + hash01(row, 15, seed)).toInt()
                val band = 0.55f + 0.45f * hash01(row / 5, 16, seed)
                val noise = hash01(column, row, seed + 17)
                val spark = hash01(column / 5, row, seed + 18) > 0.965f
                val g = if (spark) 250f else (18f + 225f * noise * noise) * band
                rgb((g * 0.96f).toInt(), g.toInt(), (g * 1.04f).toInt())
            }
        }
    }

    /** A white label with a barcode and its number, stuck on along the tilt of the head. */
    private fun barcode(img: Image, r: Rect, seed: Int) {
        val digits = (0 until 12).joinToString("") { (hash01(it, 21, seed) * 9.99f).toInt().toString() }
        // Alternating bars and gaps of one to four units, framed by thin guard bars.
        val dark = ArrayList<Boolean>()
        fun run(units: Int, on: Boolean) = repeat(units) { dark.add(on) }
        run(1, true); run(1, false); run(1, true)
        var bar = false
        var i = 0
        while (dark.size < 64) {
            run(1 + (hash01(i++, 22, seed) * hash01(i, 23, seed) * 4.5f).toInt().coerceAtMost(3), bar)
            bar = !bar
        }
        if (dark.last()) run(1, false)
        run(1, true); run(1, false); run(1, true)

        val halfBars = r.hu * 0.86f
        val margin = min(r.hu, r.hv) * 0.13f
        val textWidth = PixelFont.width(digits)
        // Small enough to fit under the bars, also on a low, wide label.
        val dot = min(2 * halfBars / textWidth, r.hv * 0.26f / PixelFont.GLYPH_H)
        val textTop = r.hv - margin - dot * PixelFont.GLYPH_H
        val barsEnd = textTop - dot * 2.5f
        paint(img, r) { u, v ->
            val ink = when {
                v < -r.hv + margin -> false
                v < barsEnd -> dark.getOrElse(floor((u + halfBars) / (2 * halfBars) * dark.size).toInt()) { false }
                else -> PixelFont.covers(digits, floor(u / dot + textWidth / 2f).toInt(), floor((v - textTop) / dot).toInt())
            }
            if (ink) rgb(14, 14, 16) else rgb(238, 237, 230)
        }
    }

    // ---- Silhouette --------------------------------------------------------

    /**
     * Turns the person behind each face black, cut out along their outline. Without an
     * outline there, at least the head becomes a black oval.
     */
    private fun silhouette(img: Image, faces: List<Box>, allFaces: List<Box>, mask: Mask?) {
        if (faces.isEmpty()) return
        val outlined = HashSet<Box>()
        if (mask != null) {
            val part = bodies(mask, img, faces, allFaces, outlined)
            if (outlined.isNotEmpty()) {
                val whole = MaskRefine.refine(img, mask)
                val chosen = MaskRefine.resample(part, img.width, img.height)
                Parallel.rows(img.width, img.height) { y0, y1 ->
                    for (i in y0 * img.width until y1 * img.width) {
                        img.pixels[i] = mixPixel(img.pixels[i], BLACK, whole[i] * smoothstep(0.2f, 0.8f, chosen[i]))
                    }
                }
            }
        }
        for (face in faces) {
            // The outline may have a hole or a soft spot, so the face itself is always filled.
            val r = if (face in outlined) headRect(img, face, emptyList(), 1f, 1f) else headRect(img, face, emptyList(), 1.25f, 1.45f)
            paint(img, r) { u, v ->
                val a = u / r.hu
                val b = v / r.hv
                if (a * a + b * b <= 1f) BLACK else 0
            }
        }
    }

    /**
     * The part of the person mask that belongs to [faces]. Walks outward from every face
     * through the mask, so people who touch are split where the walks meet, and people
     * whose face was not found or stays visible are left alone. Adds the faces that sit
     * inside the mask to [outlined].
     */
    private fun bodies(mask: Mask, img: Image, faces: List<Box>, allFaces: List<Box>, outlined: MutableSet<Box>): Mask {
        val shrink = min(1f, BODY_EDGE / max(mask.width, mask.height).toFloat())
        val w = max(1, (mask.width * shrink).roundToInt())
        val h = max(1, (mask.height * shrink).roundToInt())
        val person = MaskRefine.resample(mask, w, h)
        val stepX = img.width.toFloat() / w
        val stepY = img.height.toFloat() / h
        val owner = IntArray(w * h) { -1 }
        val cost = FloatArray(w * h) { Float.MAX_VALUE }
        // Distances count in face sizes: a big, near person reaches further than a small, far one.
        val size = FloatArray(allFaces.size) { max(1f, sqrt(allFaces[it].width * img.width * allFaces[it].height * img.height)) }
        val queue = PriorityQueue<Pair<Float, Int>>(compareBy { it.first })
        for ((f, face) in allFaces.withIndex()) {
            var cells = 0
            var inside = 0
            val xs = clampInt(((face.centerX - face.width / 4) * w).toInt(), 0, w - 1)..clampInt(((face.centerX + face.width / 4) * w).toInt(), 0, w - 1)
            val ys = clampInt(((face.centerY - face.height / 4) * h).toInt(), 0, h - 1)..clampInt(((face.centerY + face.height / 4) * h).toInt(), 0, h - 1)
            for (y in ys) for (x in xs) {
                val i = y * w + x
                cells++
                if (person[i] < PERSON) continue
                inside++
                if (cost[i] == 0f) continue
                cost[i] = 0f
                owner[i] = f
                queue.add(0f to i)
            }
            if (inside * 2 > cells && face in faces) outlined += face
        }
        while (queue.isNotEmpty()) {
            val (c, i) = queue.poll()
            if (c > cost[i]) continue
            val x = i % w
            val y = i / w
            for (ny in max(0, y - 1)..min(h - 1, y + 1)) for (nx in max(0, x - 1)..min(w - 1, x + 1)) {
                val k = ny * w + nx
                if (k == i || person[k] < PERSON) continue
                val dx = (nx - x) * stepX
                val dy = (ny - y) * stepY
                val next = c + sqrt(dx * dx + dy * dy) / size[owner[i]]
                if (next < cost[k]) {
                    cost[k] = next
                    owner[k] = owner[i]
                    queue.add(next to k)
                }
            }
        }
        // Widen each part a little, to take in the soft edge of the outline.
        repeat(3) {
            val before = owner.copyOf()
            for (y in 0 until h) for (x in 0 until w) {
                if (before[y * w + x] >= 0) continue
                for (ny in max(0, y - 1)..min(h - 1, y + 1)) for (nx in max(0, x - 1)..min(w - 1, x + 1)) {
                    if (before[ny * w + nx] >= 0) owner[y * w + x] = before[ny * w + nx]
                }
            }
        }
        val hidden = BooleanArray(allFaces.size) { allFaces[it] in faces }
        return Mask(w, h, FloatArray(w * h) { if (owner[it] >= 0 && hidden[owner[it]]) 1f else 0f })
    }

    private val BLACK = rgb(0, 0, 0)
    private const val TAPE_TEXT = "CENSORED"
    private const val BODY_EDGE = 320
    private const val PERSON = 0.4f
}
