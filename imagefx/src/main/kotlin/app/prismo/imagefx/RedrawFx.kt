package app.prismo.imagefx

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Redraws the whole photo out of small marks. */
enum class RedrawStyle(val label: String) {
    OFF("Off"),
    ASCII("ASCII"),
    TYPEWRITER("Typewriter"),
    NEWSPRINT("Newsprint"),
    COLOUR_DOTS("Colour dots"),
}

/** The photo as text characters or as print dots. */
object RedrawFx {

    /** [size] 0..1 goes from fine to coarse marks. They scale with the photo, so preview and export match. */
    fun redraw(src: Image, style: RedrawStyle, size: Float): Image = when (style) {
        RedrawStyle.OFF -> src
        RedrawStyle.ASCII -> text(src, size, onPaper = false)
        RedrawStyle.TYPEWRITER -> text(src, size, onPaper = true)
        RedrawStyle.NEWSPRINT -> newsprint(src, size)
        RedrawStyle.COLOUR_DOTS -> colourDots(src, size)
    }

    // ---- Text characters -------------------------------------------------------

    /** Characters from empty to solid, each drawn in a 6x8 cell (5x7 plus spacing). */
    private val glyphs: Array<Array<String>> = arrayOf(
        arrayOf(".....", ".....", ".....", ".....", ".....", ".....", "....."),
        arrayOf(".....", ".....", ".....", ".....", ".....", ".##..", ".##.."), // .
        arrayOf(".....", ".##..", ".##..", ".....", ".##..", ".##..", "....."), // :
        arrayOf(".....", "..#..", "..#..", "#####", "..#..", "..#..", "....."), // +
        arrayOf("#...#", "#...#", ".#.#.", "..#..", ".#.#.", "#...#", "#...#"), // X
        arrayOf(".###.", "#...#", "#...#", "#...#", "#...#", "#...#", ".###."), // O
        arrayOf(".#.#.", ".#.#.", "#####", ".#.#.", "#####", ".#.#.", ".#.#."), // #
        arrayOf(".###.", "#...#", "#...#", ".###.", "#...#", "#...#", ".###."), // 8
        arrayOf("#...#", "##..#", "##..#", "#.#.#", "#..##", "#..##", "#...#"), // N
        arrayOf(".###.", "#...#", "#.###", "#.###", "#.##.", "#....", ".###."), // @
        arrayOf("#...#", "#...#", "#.#.#", "#.#.#", "#####", "##.##", "#...#"), // W
    )

    private const val CELL_W = 6
    private const val CELL_H = 8

    /** Glyph pixels as 0/1 cells, sorted by how much ink they hold. */
    private val ramp: List<FloatArray> = glyphs.map { rows ->
        FloatArray(CELL_W * CELL_H) { i ->
            if (rows.getOrNull(i / CELL_W)?.getOrNull(i % CELL_W) == '#') 1f else 0f
        }
    }.sortedBy { it.sum() }

    private val rampInk = FloatArray(ramp.size) { ramp[it].sum() / ramp.last().sum() }

    /** For each brightness, the character whose ink is closest. */
    private val glyphFor = IntArray(256) { v ->
        rampInk.indices.minByOrNull { abs(rampInk[it] - v / 255f) } ?: 0
    }

    private fun text(src: Image, size: Float, onPaper: Boolean): Image {
        val w = src.width
        val h = src.height
        // 170 characters along the long edge at the finest, 45 at the coarsest.
        val wanted = max(4f, src.longEdge / lerp(170f, 45f, clamp01(size)))
        val cols = max(1, (w / wanted).toInt())
        val rows = max(1, (h / (wanted * CELL_H / CELL_W)).toInt())
        val cw = w.toFloat() / cols
        val ch = h.toFloat() / rows
        val cells = cellAverages(src, cols, rows)
        val (low, high) = SensorFx.percentiles(cells, 0.02f, 0.98f)
        val range = max(0.15f, high - low)
        // Few characters mean little detail, so exaggerate what stands out from its surroundings.
        val around = Ops.blur(cells, max(1.5f, cells.longEdge * 0.03f))
        val glyph = IntArray(cols * rows)
        val ink = IntArray(cols * rows)
        val tones = FloatArray(cols * rows)
        for (i in glyph.indices) {
            val p = cells.pixels[i]
            val l = luma(red(p).toFloat(), green(p).toFloat(), blue(p).toFloat()) / 255f
            val q = around.pixels[i]
            val nearby = luma(red(q).toFloat(), green(q).toFloat(), blue(q).toFloat()) / 255f
            val tone = smoothstep(-0.05f, 1.02f, (l - low + 0.9f * (l - nearby)) / range)
            tones[i] = tone
            glyph[i] = glyphFor[((if (onPaper) 1f - tone else tone) * 255f).toInt()]
            // On black the characters carry the photo's colour, brightened to make up for the gaps.
            val lift = min((0.45f + 0.75f * tone) / max(l, 0.02f), 255f / max(1, max(red(p), max(green(p), blue(p)))))
            ink[i] = if (onPaper) TYPE_INK else rgb((red(p) * lift).toInt(), (green(p) * lift).toInt(), (blue(p) * lift).toInt())
        }
        val out = IntArray(w * h)
        Parallel.rows(w, h) { y0, y1 ->
            for (y in y0 until y1) {
                val cy = min(((y + 0.5f) / ch).toInt(), rows - 1)
                val gy = (y - cy * ch) / ch * CELL_H
                for (x in 0 until w) {
                    val cx = min(((x + 0.5f) / cw).toInt(), cols - 1)
                    val c = cy * cols + cx
                    val gx = (x - cx * cw) / cw * CELL_W
                    val cover = coverage(ramp[glyph[c]], gx, gy, CELL_W / cw, CELL_H / ch)
                    val paper = if (onPaper) mixPixel(PAPER, TYPE_INK, SMUDGE * (1f - tones[c])) else mixPixel(SCREEN, cells.pixels[c], 0.3f)
                    out[y * w + x] = mixPixel(paper, ink[c], cover)
                }
            }
        }
        return Image(w, h, out)
    }

    /** How much of the box at ([x], [y]), [bw] x [bh] glyph pixels large, is inked. */
    private fun coverage(glyph: FloatArray, x: Float, y: Float, bw: Float, bh: Float): Float {
        val xa = max(0f, x)
        val ya = max(0f, y)
        val xb = min(CELL_W.toFloat(), x + bw)
        val yb = min(CELL_H.toFloat(), y + bh)
        var sum = 0f
        var gy = ya.toInt()
        while (gy < yb && gy < CELL_H) {
            val oy = min(yb, gy + 1f) - max(ya, gy.toFloat())
            var gx = xa.toInt()
            while (gx < xb && gx < CELL_W) {
                sum += glyph[gy * CELL_W + gx] * oy * (min(xb, gx + 1f) - max(xa, gx.toFloat()))
                gx++
            }
            gy++
        }
        return clamp01(sum / (bw * bh))
    }

    /** The average colour of each cell of a [cols] x [rows] grid. */
    private fun cellAverages(src: Image, cols: Int, rows: Int): Image {
        val out = IntArray(cols * rows)
        Parallel.ranges(rows, src.width * src.height / rows) { r0, r1 ->
            for (cy in r0 until r1) for (cx in 0 until cols) {
                val xa = (cx.toLong() * src.width / cols).toInt()
                val xb = max(xa + 1, ((cx + 1L) * src.width / cols).toInt())
                val ya = (cy.toLong() * src.height / rows).toInt()
                val yb = max(ya + 1, ((cy + 1L) * src.height / rows).toInt())
                var r = 0L
                var g = 0L
                var b = 0L
                for (y in ya until yb) for (x in xa until xb) {
                    val p = src.pixels[y * src.width + x]
                    r += red(p); g += green(p); b += blue(p)
                }
                val n = (xb - xa).toLong() * (yb - ya)
                out[cy * cols + cx] = rgb((r / n).toInt(), (g / n).toInt(), (b / n).toInt())
            }
        }
        return Image(cols, rows, out)
    }

    // ---- Print dots ------------------------------------------------------------

    /** Black dots on yellowed paper. */
    private fun newsprint(src: Image, size: Float): Image {
        val pitch = pitch(src, size)
        val soft = Ops.blur(src, pitch * 0.25f)
        val (low, high) = SensorFx.percentiles(soft, 0.02f, 0.98f)
        val range = max(0.15f, high - low)
        val screen = Screen(45f, pitch)
        return Image(src.width, src.height, Parallel.pixels(src.width, src.height) { i ->
            val p = soft.pixels[i]
            val l = luma(red(p).toFloat(), green(p).toFloat(), blue(p).toFloat()) / 255f
            // Ink spreads on cheap paper, so aim a little lighter than the photo.
            val dark = (1f - clamp01((l - low) / range)) * 0.94f
            mixPixel(PAPER, NEWS_INK, screen.ink(i % src.width, i / src.width, dark))
        })
    }

    /** Four-colour comic printing: cyan, magenta, yellow and black dots, each at its own angle. */
    private fun colourDots(src: Image, size: Float): Image {
        val pitch = pitch(src, size)
        val soft = Ops.blur(src, pitch * 0.2f)
        val cyan = Screen(15f, pitch)
        val magenta = Screen(75f, pitch)
        val yellow = Screen(0f, pitch)
        val black = Screen(45f, pitch)
        return Image(src.width, src.height, Parallel.pixels(src.width, src.height) { i ->
            val x = i % src.width
            val y = i / src.width
            val p = soft.pixels[i]
            var c = 1f - red(p) / 255f
            var m = 1f - green(p) / 255f
            var ye = 1f - blue(p) / 255f
            // Black takes over what the three inks share, but only in the darker parts.
            val shared = min(c, min(m, ye))
            val k = shared * smoothstep(0.2f, 0.9f, shared)
            c = (c - k) / (1.001f - k)
            m = (m - k) / (1.001f - k)
            ye = (ye - k) / (1.001f - k)
            val ic = cyan.ink(x, y, c)
            val im = magenta.ink(x, y, m)
            val iy = yellow.ink(x, y, ye)
            val ik = 1f - 0.92f * black.ink(x, y, k)
            // Inks are transparent: each one filters the light the others leave.
            rgb(
                (252f * (1f - ic) * (1f - 0.07f * im) * ik).toInt(),
                (249f * (1f - 0.34f * ic) * (1f - 0.93f * im) * (1f - 0.06f * iy) * ik).toInt(),
                (240f * (1f - 0.08f * ic) * (1f - 0.42f * im) * (1f - 0.95f * iy) * ik).toInt(),
            )
        })
    }

    /** Distance between dots in pixels. */
    private fun pitch(src: Image, size: Float): Float = max(3f, src.longEdge / lerp(230f, 60f, clamp01(size)))

    /** A halftone screen: a grid of dots turned by [degrees], that grow and merge as the tone gets darker. */
    private class Screen(degrees: Float, pitch: Float) {
        private val cosA = cos(degrees * PI.toFloat() / 180f) / pitch
        private val sinA = sin(degrees * PI.toFloat() / 180f) / pitch
        // Half the change of the screen across one pixel, so dot edges are smooth but crisp.
        private val soft = min(0.5f, 1.6f / pitch)

        /** Ink coverage at a pixel for a tone of 0 (blank) to 1 (solid). */
        fun ink(x: Int, y: Int, tone: Float): Float {
            if (tone <= 0.01f) return 0f
            if (tone >= 0.99f) return 1f
            val u = x * cosA + y * sinA
            val v = y * cosA - x * sinA
            val height = (wave(u) + wave(v)) / 2f
            return clamp01(0.5f + (height - LEVELS[(tone * 255f).toInt()]) / (2f * soft))
        }
    }

    private val WAVE = FloatArray(1024) { cos(it * 2.0 * PI / 1024).toFloat() }

    private fun wave(t: Float): Float = WAVE[(t * 1024f).toInt() and 1023]

    /** The height above which exactly that share of the screen lies, so a tone prints at its true darkness. */
    private val LEVELS: FloatArray = run {
        val n = 128
        val heights = FloatArray(n * n) { i ->
            ((cos((i % n + 0.5) * 2 * PI / n) + cos((i / n + 0.5) * 2 * PI / n)) / 2).toFloat()
        }
        heights.sort()
        FloatArray(256) { v -> heights[((1f - v / 255f) * (heights.size - 1)).toInt()] }
    }

    /** How much a full character darkens the paper around it, like a worn ribbon. */
    private const val SMUDGE = 0.35f

    private val PAPER = rgb(238, 230, 210)
    private val TYPE_INK = rgb(32, 28, 36)
    private val NEWS_INK = rgb(28, 26, 28)
    private val SCREEN = rgb(6, 7, 10)
}
