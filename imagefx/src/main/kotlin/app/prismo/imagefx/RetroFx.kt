package app.prismo.imagefx

import java.util.Calendar
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Date imprint burned into the corner of the photo. */
enum class DateStamp(val label: String) {
    OFF("Off"),
    CAMCORDER("Camcorder"),
    FILM("Film date"),
    SECURITY("Security cam"),
}

/** A border or overlay that frames the whole photo. */
enum class FrameStyle(val label: String) {
    OFF("Off"),
    FILM_STRIP("Film strip"),
    INSTANT("Instant"),
    VIEWFINDER("Viewfinder"),
    GOGGLES("Goggles"),
}

/** The moment printed by [DateStamp]. Month is 1..12, hour 0..23. */
data class StampDate(val year: Int, val month: Int, val day: Int, val hour: Int = 12, val minute: Int = 0) {
    companion object {
        fun now(): StampDate {
            val c = Calendar.getInstance()
            return StampDate(
                c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH),
                c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE),
            )
        }
    }
}

/** Analog-era effects: VHS tape, date imprints and camera frames. */
object RetroFx {

    private val MONTHS = arrayOf("JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC")

    // ---- VHS -----------------------------------------------------------------

    /**
     * Home-video tape: smeared colour that lags behind the picture, wobbling lines,
     * a tracking band and head-switching noise along the bottom edge.
     */
    fun vhs(src: Image, amount: Float, seed: Int = 31): Image {
        if (amount <= 0f) return src
        val w = src.width
        val h = src.height
        val d = src.longEdge.toFloat()
        // Tape stores colour at a fraction of the luma resolution, so chroma is smeared sideways.
        val chroma = blurRows(src, max(1, (w * 0.018f * amount).roundToInt()))
        val chromaShift = (w * 0.01f * amount).roundToInt()
        val bandCenter = h * (0.68f + 0.2f * hash01(seed, 1, seed))
        val bandHalf = h * 0.025f
        val switchStart = h * 0.975f
        val out = IntArray(w * h)
        for (y in 0 until h) {
            // Slow wobble plus a little per-line jitter.
            var offset = d * 0.0015f * amount * (sin(y / d * 40f + seed) + (hash01(0, y, seed) - 0.5f))
            val band = 1f - smoothstep(0f, bandHalf, abs(y - bandCenter))
            offset += band * d * 0.02f * amount * hash01(1, y / 3, seed)
            val switching = smoothstep(switchStart, h.toFloat(), y.toFloat())
            offset += switching * d * 0.03f * amount
            val shift = offset.roundToInt()
            val row = y * w
            for (x in 0 until w) {
                val sx = clampInt(x - shift, 0, w - 1)
                val p = src.pixels[row + sx]
                val c = chroma.pixels[row + clampInt(sx - chromaShift, 0, w - 1)]
                // Luma from the sharp picture, colour from the smeared one.
                val yl = luma(red(p).toFloat(), green(p).toFloat(), blue(p).toFloat())
                val cl = luma(red(c).toFloat(), green(c).toFloat(), blue(c).toFloat())
                val sat = 1.45f
                var r = yl + (red(c) - cl) * sat
                var g = yl + (green(c) - cl) * sat
                var b = yl + (blue(c) - cl) * sat
                // Lifted, slightly warm blacks and soft highlights.
                r = 12f + r * 0.93f
                g = 8f + g * 0.92f
                b = 14f + b * 0.9f
                // Tracking band and head switching add white streaks.
                val noisy = max(band, switching)
                if (noisy > 0f) {
                    val streak = hash01(x / max(1, (d * 0.02f).toInt()), y, seed + 7)
                    if (streak > 1f - 0.35f * noisy) {
                        val k = noisy * amount * 0.8f
                        r = lerp(r, 235f, k); g = lerp(g, 235f, k); b = lerp(b, 240f, k)
                    }
                }
                val o = rgb(r.toInt(), g.toInt(), b.toInt())
                out[row + x] = mixPixel(src.pixels[row + x], o, min(1f, amount * 1.6f))
            }
        }
        return Image(w, h, out)
    }

    /** Horizontal box blur of every row. */
    private fun blurRows(src: Image, radius: Int): Image {
        val w = src.width
        val out = IntArray(src.pixels.size)
        val div = 2 * radius + 1
        for (y in 0 until src.height) {
            val row = y * w
            var sr = 0
            var sg = 0
            var sb = 0
            for (i in -radius..radius) {
                val c = src.pixels[row + clampInt(i, 0, w - 1)]
                sr += red(c); sg += green(c); sb += blue(c)
            }
            for (x in 0 until w) {
                out[row + x] = rgb(sr / div, sg / div, sb / div)
                val gone = src.pixels[row + max(x - radius, 0)]
                val next = src.pixels[row + min(x + radius + 1, w - 1)]
                sr += red(next) - red(gone)
                sg += green(next) - green(gone)
                sb += blue(next) - blue(gone)
            }
        }
        return Image(w, src.height, out)
    }

    // ---- Date stamps -----------------------------------------------------------

    /**
     * [inViewfinder] leaves out the PLAY marker, since the viewfinder frame shows REC there.
     * The security clock moves to another corner rather than cover one of the [faces].
     */
    fun dateStamp(src: Image, style: DateStamp, date: StampDate, inViewfinder: Boolean = false, faces: List<Box> = emptyList()): Image = when (style) {
        DateStamp.OFF -> src
        DateStamp.CAMCORDER -> camcorderStamp(src, date, showPlay = !inViewfinder)
        DateStamp.FILM -> filmStamp(src, date)
        DateStamp.SECURITY -> SurveillanceFx.clock(src, date, faces, inViewfinder)
    }

    /** White on-screen-display text, the way a camcorder burns it into the tape. */
    private fun camcorderStamp(src: Image, date: StampDate, showPlay: Boolean): Image {
        val w = src.width
        val h = src.height
        val s = max(2, (src.longEdge * 0.0052f).roundToInt())
        val margin = textInset(w, h)
        val hour12 = if (date.hour % 12 == 0) 12 else date.hour % 12
        val time = "${if (date.hour < 12) "AM" else "PM"} $hour12:${date.minute.toString().padStart(2, '0')}"
        val day = "${MONTHS[(date.month - 1).coerceIn(0, 11)]}. ${date.day} ${date.year}"
        val text = FloatArray(w * h)
        val lineH = (PixelFont.GLYPH_H + 3) * s
        if (showPlay) PixelFont.draw(text, w, h, "> PLAY", margin, margin, s)
        PixelFont.draw(text, w, h, time, w - margin - PixelFont.width(time) * s, h - margin - lineH - PixelFont.GLYPH_H * s, s)
        PixelFont.draw(text, w, h, day, w - margin - PixelFont.width(day) * s, h - margin - PixelFont.GLYPH_H * s, s)
        val out = src.pixels.copyOf()
        paintShadow(out, text, w, h, max(1, s / 2), 0.55f)
        paint(out, text, rgb(245, 245, 240), 0.95f)
        return Image(w, h, out)
    }

    /** Glowing orange seven-segment digits, like a point-and-shoot film camera prints. */
    private fun filmStamp(src: Image, date: StampDate): Image {
        val w = src.width
        val h = src.height
        val digitH = src.longEdge * 0.034f
        val digitW = digitH * 0.55f
        val gap = digitW * 0.45f
        val text = "'${(date.year % 100).toString().padStart(2, '0')} ${date.month} ${date.day.toString().padStart(2, ' ')}"
        val totalW = text.sumOf { (if (it == '\'') digitW * 0.35f + gap else if (it == ' ') gap * 1.2f else digitW + gap).toDouble() }.toFloat()
        val margin = min(w, h) * 0.07f
        var x = w - margin - totalW
        val top = h - margin - digitH
        val mask = FloatArray(w * h)
        for (ch in text) {
            when (ch) {
                '\'' -> {
                    sevenSegments(mask, w, h, x, top, digitW, digitH, intArrayOf(5))
                    x += digitW * 0.35f + gap
                }
                ' ' -> x += gap * 1.2f
                else -> {
                    sevenSegments(mask, w, h, x, top, digitW, digitH, SEGMENTS[ch - '0'])
                    x += digitW + gap
                }
            }
        }
        // Glow: blur the lit digits within their bounding box only.
        val bx0 = max(0, (w - margin - totalW - digitH).toInt())
        val by0 = max(0, (top - digitH * 0.6f).toInt())
        val bx1 = min(w, (w - margin + digitH).toInt())
        val by1 = min(h, (top + digitH * 1.6f).toInt())
        val bw = bx1 - bx0
        val bh = by1 - by0
        val region = Image(bw, bh, IntArray(bw * bh) { i ->
            val v = (mask[(by0 + i / bw) * w + bx0 + i % bw] * 255f).toInt()
            rgb(v, v, v)
        })
        val glow = Ops.blur(region, digitH * 0.35f)
        val out = src.pixels.copyOf()
        for (yy in 0 until bh) for (xx in 0 until bw) {
            val i = (by0 + yy) * w + bx0 + xx
            val gl = green(glow.pixels[yy * bw + xx]) / 255f * 1.4f
            val core = mask[i]
            val p = out[i]
            // Screen an orange glow, then a hot yellow-orange core.
            var r = red(p) + (255 - red(p)) * clamp01(gl * 0.95f)
            var g = green(p) + (255 - green(p)) * clamp01(gl * 0.38f)
            var b = blue(p) + (255 - blue(p)) * clamp01(gl * 0.08f)
            r = lerp(r, 255f, core * 0.9f)
            g = lerp(g, 170f, core * 0.9f)
            b = lerp(b, 70f, core * 0.9f)
            out[i] = rgb(r.toInt(), g.toInt(), b.toInt())
        }
        return Image(w, h, out)
    }

    // Segments: 0 top, 1 top-right, 2 bottom-right, 3 bottom, 4 bottom-left, 5 top-left, 6 middle.
    private val SEGMENTS = arrayOf(
        intArrayOf(0, 1, 2, 3, 4, 5), intArrayOf(1, 2), intArrayOf(0, 1, 6, 4, 3), intArrayOf(0, 1, 6, 2, 3),
        intArrayOf(5, 6, 1, 2), intArrayOf(0, 5, 6, 2, 3), intArrayOf(0, 5, 6, 4, 2, 3), intArrayOf(0, 1, 2),
        intArrayOf(0, 1, 2, 3, 4, 5, 6), intArrayOf(0, 1, 2, 3, 5, 6),
    )

    /** Fills the lit segments of one italic seven-segment digit into [mask]. */
    private fun sevenSegments(
        mask: FloatArray, w: Int, h: Int, left: Float, top: Float, dw: Float, dh: Float, lit: IntArray,
    ) {
        val t = dh * 0.13f
        val half = dh / 2f
        val slant = 0.12f
        // Each segment as a rectangle in unslanted digit space: x0, y0, x1, y1.
        val rects = arrayOf(
            floatArrayOf(t * 0.6f, 0f, dw - t * 0.6f, t),
            floatArrayOf(dw - t, t * 0.6f, dw, half - t * 0.3f),
            floatArrayOf(dw - t, half + t * 0.3f, dw, dh - t * 0.6f),
            floatArrayOf(t * 0.6f, dh - t, dw - t * 0.6f, dh),
            floatArrayOf(0f, half + t * 0.3f, t, dh - t * 0.6f),
            floatArrayOf(0f, t * 0.6f, t, half - t * 0.3f),
            floatArrayOf(t * 0.6f, half - t / 2f, dw - t * 0.6f, half + t / 2f),
        )
        val x0 = max(0, left.toInt() - 1)
        val x1 = min(w - 1, (left + dw + dh * slant).toInt() + 1)
        val y0 = max(0, top.toInt())
        val y1 = min(h - 1, (top + dh).toInt())
        for (y in y0..y1) for (x in x0..x1) {
            val ly = y + 0.5f - top
            val lx = x + 0.5f - left - (dh - ly) * slant
            for (s in lit) {
                val r = rects[s]
                if (lx >= r[0] && lx <= r[2] && ly >= r[1] && ly <= r[3]) {
                    mask[y * w + x] = 1f
                    break
                }
            }
        }
    }

    // ---- Frames ------------------------------------------------------------------

    fun frame(src: Image, style: FrameStyle, seed: Int = 3): Image = when (style) {
        FrameStyle.OFF -> src
        FrameStyle.FILM_STRIP ->
            if (src.height >= src.width) filmStrip(src) else rotateCcw(filmStrip(rotateCw(src)))
        FrameStyle.INSTANT -> instant(src, seed)
        FrameStyle.VIEWFINDER -> viewfinder(src)
        FrameStyle.GOGGLES -> SensorFx.goggles(src)
    }

    /** A scanned 35mm negative strip: sprocket holes, edge markings, a rounded frame window. */
    private fun filmStrip(src: Image): Image {
        val w = src.width
        val h = src.height
        val band = (w * 0.1f).roundToInt()
        val frameGap = (h * 0.018f).roundToInt()
        val winW = w - 2 * band
        val winH = h - 2 * frameGap
        val window = cover(src, winW, winH)
        val base = rgb(14, 11, 9)
        val out = IntArray(w * h) { base }
        val radius = w * 0.012f
        for (y in 0 until winH) for (x in 0 until winW) {
            if (outsideRounded(x, y, winW, winH, radius)) continue
            out[(y + frameGap) * w + x + band] = window.pixels[y * winW + x]
        }
        // Sprocket holes on both edges, lit from behind like a light table.
        val holeW = band * 0.42f
        val holeH = holeW * 0.72f
        val pitch = holeH * 2.05f
        val hole = rgb(236, 230, 218)
        val count = (h / pitch).toInt() + 1
        val offsetY = (h - (count - 1) * pitch) / 2f
        for (k in 0 until count) {
            val cy = offsetY + k * pitch
            for (cx in floatArrayOf(band * 0.36f, w - band * 0.36f)) {
                roundedRect(out, w, h, cx - holeW / 2f, cy - holeH / 2f, holeW, holeH, holeH * 0.22f, hole)
            }
        }
        // Orange edge markings running along the film, between the holes and the picture.
        val s = max(1, (band * 0.075f).roundToInt())
        val marks = FloatArray(w * h)
        val textX = (band * 0.66f).roundToInt()
        PixelFont.draw(marks, w, h, "przm 400", textX, (h * 0.12f).toInt(), s, vertical = true)
        PixelFont.draw(marks, w, h, "24 > 24A", textX, (h * 0.62f).toInt(), s, vertical = true)
        PixelFont.draw(marks, w, h, "> 25", w - band + (band * 0.12f).roundToInt(), (h * 0.4f).toInt(), s, vertical = true)
        paint(out, marks, rgb(235, 140, 50), 0.9f)
        return Image(w, h, out)
    }

    /** Instant film: a creamy border with a deep chin, and a faint paper texture. */
    private fun instant(src: Image, seed: Int): Image {
        val w = src.width
        val h = src.height
        val side = (min(w, h) * 0.06f).roundToInt()
        val chin = (h * 0.17f).roundToInt()
        val winW = w - 2 * side
        val winH = h - side - chin
        val window = cover(src, winW, winH)
        val out = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val inside = x >= side && x < side + winW && y >= side && y < side + winH
            out[y * w + x] = if (inside) {
                // A slight inner shadow where the picture meets the border.
                val edge = min(min(x - side, side + winW - 1 - x), min(y - side, side + winH - 1 - y))
                val shade = if (edge < 3) 0.8f + 0.066f * edge else 1f
                val p = window.pixels[(y - side) * winW + x - side]
                rgb((red(p) * shade).toInt(), (green(p) * shade).toInt(), (blue(p) * shade).toInt())
            } else {
                val n = (hash01(x / 2, y / 2, seed) - 0.5f) * 6f
                rgb((242 + n).toInt(), (239 + n).toInt(), (231 + n).toInt())
            }
        }
        return Image(w, h, out)
    }

    /** A camcorder viewfinder: REC light, battery, corner brackets and timecode. */
    private fun viewfinder(src: Image): Image {
        val w = src.width
        val h = src.height
        val d = src.longEdge
        val s = max(2, (d * 0.0055f).roundToInt())
        val inset = (min(w, h) * 0.045f).roundToInt()
        val thick = max(2, (d * 0.0035f).roundToInt())
        val arm = (min(w, h) * 0.09f).roundToInt()
        val white = FloatArray(w * h)
        // Corner brackets.
        for ((cx, cy, dx, dy) in listOf(
            intArrayOf(inset, inset, 1, 1), intArrayOf(w - inset, inset, -1, 1),
            intArrayOf(inset, h - inset, 1, -1), intArrayOf(w - inset, h - inset, -1, -1),
        )) {
            fillRect(white, w, h, min(cx, cx + dx * arm), if (dy > 0) cy else cy - thick, arm, thick)
            fillRect(white, w, h, if (dx > 0) cx else cx - thick, min(cy, cy + dy * arm), thick, arm)
        }
        // Centre cross.
        val c = (min(w, h) * 0.025f).roundToInt()
        fillRect(white, w, h, w / 2 - c, h / 2 - thick / 2, 2 * c, thick)
        fillRect(white, w, h, w / 2 - thick / 2, h / 2 - c, thick, 2 * c)
        // Text and battery, inside the brackets.
        val pad = textInset(w, h)
        PixelFont.draw(white, w, h, "REC", pad + 9 * s, pad, s)
        // Under REC, so the bottom stays free for the camcorder date.
        PixelFont.draw(white, w, h, "SP 0:12:24", pad, pad + (PixelFont.GLYPH_H + 4) * s, s)
        val batW = 12 * s
        val batH = PixelFont.GLYPH_H * s
        val bx = w - pad - batW - s
        strokeRect(white, w, h, bx, pad, batW, batH, s)
        fillRect(white, w, h, bx + batW, pad + batH / 3, s, batH / 3)
        for (k in 0 until 3) fillRect(white, w, h, bx + 2 * s + k * 3 * s, pad + 2 * s, 2 * s, batH - 4 * s)
        val red = FloatArray(w * h)
        PixelFont.draw(red, w, h, "*", pad, pad, s)
        val out = src.pixels.copyOf()
        paintShadow(out, white, w, h, max(1, s / 2), 0.5f)
        paint(out, white, rgb(250, 250, 250), 0.92f)
        paint(out, red, rgb(255, 40, 40), 1f)
        return Image(w, h, out)
    }

    // ---- Helpers -------------------------------------------------------------------

    /** Shared margin for overlay text, so the stamp and the viewfinder line up. */
    private fun textInset(w: Int, h: Int): Int = (min(w, h) * 0.085f).roundToInt()

    /** Scales and centre-crops [src] to fill exactly [w] x [h]. */
    internal fun cover(src: Image, w: Int, h: Int): Image {
        val scale = max(w.toFloat() / src.width, h.toFloat() / src.height)
        val cw = min(src.width, (w / scale).roundToInt().coerceAtLeast(1))
        val ch = min(src.height, (h / scale).roundToInt().coerceAtLeast(1))
        val cropped = Ops.crop(src, (src.width - cw) / 2, (src.height - ch) / 2, cw, ch)
        return Ops.resize(cropped, w, h)
    }

    private fun outsideRounded(x: Int, y: Int, w: Int, h: Int, r: Float): Boolean {
        val dx = max(max(r - x - 0.5f, x + 0.5f - (w - r)), 0f)
        val dy = max(max(r - y - 0.5f, y + 0.5f - (h - r)), 0f)
        return dx * dx + dy * dy > r * r
    }

    private fun roundedRect(out: IntArray, w: Int, h: Int, x: Float, y: Float, rw: Float, rh: Float, r: Float, color: Int) {
        val x0 = max(0, x.toInt())
        val y0 = max(0, y.toInt())
        val x1 = min(w, (x + rw).toInt() + 1)
        val y1 = min(h, (y + rh).toInt() + 1)
        for (yy in y0 until y1) for (xx in x0 until x1) {
            val lx = xx - x
            val ly = yy - y
            if (lx < 0 || ly < 0 || lx > rw || ly > rh) continue
            if (!outsideRounded(lx.toInt(), ly.toInt(), rw.toInt(), rh.toInt(), r)) out[yy * w + xx] = color
        }
    }

    private fun fillRect(mask: FloatArray, w: Int, h: Int, x: Int, y: Int, rw: Int, rh: Int) {
        for (yy in max(0, y) until min(h, y + rh)) for (xx in max(0, x) until min(w, x + rw)) mask[yy * w + xx] = 1f
    }

    private fun strokeRect(mask: FloatArray, w: Int, h: Int, x: Int, y: Int, rw: Int, rh: Int, t: Int) {
        fillRect(mask, w, h, x, y, rw, t)
        fillRect(mask, w, h, x, y + rh - t, rw, t)
        fillRect(mask, w, h, x, y, t, rh)
        fillRect(mask, w, h, x + rw - t, y, t, rh)
    }

    /** Blends [color] into [out] wherever [mask] is set. */
    private fun paint(out: IntArray, mask: FloatArray, color: Int, opacity: Float) {
        for (i in out.indices) if (mask[i] > 0f) out[i] = mixPixel(out[i], color, mask[i] * opacity)
    }

    /** Darkens a copy of [mask] shifted down and right, so overlay text reads on bright photos. */
    private fun paintShadow(out: IntArray, mask: FloatArray, w: Int, h: Int, offset: Int, opacity: Float) {
        val black = rgb(0, 0, 0)
        for (y in offset until h) for (x in offset until w) {
            val m = mask[(y - offset) * w + x - offset]
            if (m > 0f) out[y * w + x] = mixPixel(out[y * w + x], black, m * opacity)
        }
    }

    internal fun rotateCw(src: Image): Image {
        val w = src.width
        val h = src.height
        val out = IntArray(w * h)
        // New image is h wide and w tall.
        for (y in 0 until h) for (x in 0 until w) out[x * h + (h - 1 - y)] = src.pixels[y * w + x]
        return Image(h, w, out)
    }

    internal fun rotateCcw(src: Image): Image {
        val w = src.width
        val h = src.height
        val out = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) out[(w - 1 - x) * h + y] = src.pixels[y * w + x]
        return Image(h, w, out)
    }
}
