package app.prismo.imagefx

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Which way the picture flows when it is datamoshed. */
enum class MoshStyle(val label: String) {
    MELT("Melt"),
    DRIFT("Drift"),
    BURST("Burst"),
}

/** The end of each pixel-sorted streak that the brightest pixels run to. */
enum class SortDirection(val label: String, internal val vertical: Boolean, internal val forward: Boolean) {
    DOWN("Down", true, true),
    UP("Up", true, false),
    LEFT("Left", false, false),
    RIGHT("Right", false, true),
}

/** Effects that pull the photo itself apart into streaks. */
object StreakFx {

    // ---- Datamosh ----------------------------------------------------------

    private const val MOSH_STEPS = 12
    private const val BLOCKS_ACROSS = 72

    /**
     * The look of a video that lost its key frame: blocks of the photo keep moving along
     * stale motion vectors, so it melts and drags while other blocks stay put.
     *
     * Every pixel is traced back through [MOSH_STEPS] rounds of block motion to the place it
     * came from. Positions are relative to the long edge, so preview and export match.
     */
    fun datamosh(
        src: Image,
        amount: Float,
        style: MoshStyle,
        personMask: Mask? = null,
        backgroundOnly: Boolean = false,
        seed: Int = 61,
    ): Image {
        if (amount <= 0f) return src
        val w = src.width
        val h = src.height
        val edge = src.longEdge.toFloat()
        val block = edge / BLOCKS_ACROSS
        val cols = (w / block).toInt() + 1
        val rows = (h / block).toInt() + 1
        val vx = FloatArray(cols * rows)
        val vy = FloatArray(cols * rows)
        val reach = amount * edge * 0.42f / MOSH_STEPS
        // More of the picture comes loose as the amount goes up.
        val gate = 0.72f - 0.55f * amount
        for (by in 0 until rows) for (bx in 0 until cols) {
            val i = by * cols + bx
            val loose = smoothstep(gate, gate + 0.22f, noise(bx / 9f, by / 9f, seed))
            val jitter = 0.65f + 0.7f * hash01(bx, by, seed + 1)
            val turn = noise(bx / 6f, by / 6f, seed + 2) - 0.5f
            when (style) {
                MoshStyle.MELT -> {
                    // Neighbouring columns run at their own speed, like drips.
                    val drip = 0.25f + 1.1f * noise(bx / 2.2f, by / 22f, seed + 3)
                    vx[i] = reach * loose * turn * 0.35f
                    vy[i] = reach * loose * drip * jitter
                }
                MoshStyle.DRIFT -> {
                    val sweep = 0.3f + 1.0f * noise(bx / 22f, by / 2.2f, seed + 3)
                    vx[i] = reach * loose * sweep * jitter
                    vy[i] = reach * loose * turn * 0.6f
                }
                MoshStyle.BURST -> {
                    val dx = (bx + 0.5f) * block - w / 2f
                    val dy = (by + 0.5f) * block - h / 2f
                    val r = max(block, sqrt(dx * dx + dy * dy))
                    val push = reach * loose * jitter * min(1f, r / (edge * 0.2f)) * 0.9f
                    vx[i] = push * (dx / r + turn * 0.7f)
                    vy[i] = push * (dy / r - turn * 0.7f)
                }
            }
        }
        val keep = if (backgroundOnly && personMask != null) MaskRefine.refine(src, personMask) else null
        val out = IntArray(w * h)
        Parallel.rows(w * MOSH_STEPS, h) { ya, yb ->
            for (y in ya until yb) for (x in 0 until w) {
                val i = y * w + x
                val p = src.pixels[i]
                val stay = keep?.get(i) ?: 0f
                if (stay >= 1f) {
                    out[i] = p
                    continue
                }
                var px = x.toFloat()
                var py = y.toFloat()
                for (step in 0 until MOSH_STEPS) {
                    val b = clampInt((py / block).toInt(), 0, rows - 1) * cols + clampInt((px / block).toInt(), 0, cols - 1)
                    px -= vx[b]
                    py -= vy[b]
                }
                val dx = px - x
                val dy = py - y
                if (dx == 0f && dy == 0f) {
                    out[i] = p
                    continue
                }
                val moved = Ops.sample(src, px, py)
                // Video stores colour more coarsely than brightness, so it lags behind and bleeds.
                val tint = Ops.sample(src, px + dx * 0.12f, py + dy * 0.12f)
                val shift = lumaOf(moved) - lumaOf(tint)
                val mosh = rgb(red(tint) + shift, green(tint) + shift, blue(tint) + shift)
                out[i] = mixPixel(mosh, p, stay)
            }
        }
        return Image(w, h, out)
    }

    // ---- Pixel sort --------------------------------------------------------

    /** Streaks are sorted at this size, so they are equally wide in the preview and the export. */
    private const val SORT_EDGE = 1080

    /**
     * Pixel sorting: along every line, runs of bright pixels are put in order of brightness,
     * which turns them into smooth streaks. Darker parts keep their detail. A higher
     * [amount] takes in darker tones and allows longer streaks.
     */
    fun pixelSort(
        src: Image,
        amount: Float,
        direction: SortDirection,
        personMask: Mask? = null,
        backgroundOnly: Boolean = false,
        seed: Int = 83,
    ): Image {
        if (amount <= 0f) return src
        val small = Ops.fit(src, SORT_EDGE)
        val sw = small.width
        val sh = small.height
        // Judge brightness on a slightly soft copy, so noise doesn't chop the streaks up.
        val tone = Ops.blur(small, 3f)
        val smallKeep = if (backgroundOnly && personMask != null) MaskRefine.refine(small, personMask) else null
        val threshold = brightnessAt(tone, 1f - (0.2f + 0.7f * amount))

        val lines = if (direction.vertical) sw else sh
        val length = if (direction.vertical) sh else sw
        val stride = if (direction.vertical) sw else 1
        val lineStride = if (direction.vertical) 1 else sw
        val longest = small.longEdge * (0.06f + 0.6f * amount)
        val sorted = small.pixels.copyOf()
        val streak = BooleanArray(sw * sh)
        Parallel.ranges(lines, length * 4) { l0, l1 ->
            val run = LongArray(length)
            for (line in l0 until l1) {
                val base = line * lineStride
                val floor = threshold + ((hash01(line, 0, seed) - 0.5f) * 24f).roundToInt()
                var at = 0
                var piece = 0
                while (at < length) {
                    val first = base + at * stride
                    if (!sortable(tone, smallKeep, first, floor)) {
                        at++
                        continue
                    }
                    piece++
                    val limit = max(2, (longest * (0.3f + 0.7f * hash01(line, piece, seed + 1))).toInt())
                    var end = at + 1
                    while (end < length && end - at < limit && sortable(tone, smallKeep, base + end * stride, floor)) end++
                    val n = end - at
                    for (k in 0 until n) {
                        val p = small.pixels[base + (at + k) * stride]
                        run[k] = (lumaOf(p).toLong() shl 32) or (p.toLong() and 0xFFFFFFFFL)
                    }
                    run.sort(0, n)
                    for (k in 0 until n) {
                        val i = base + (at + if (direction.forward) k else n - 1 - k) * stride
                        sorted[i] = run[k].toInt()
                        streak[i] = true
                    }
                    at = end
                }
            }
        }

        val w = src.width
        val h = src.height
        val keep = when {
            smallKeep == null -> null
            small === src -> smallKeep
            else -> MaskRefine.refine(src, personMask!!)
        }
        val out = IntArray(w * h)
        Parallel.rows(w, h) { ya, yb ->
            for (y in ya until yb) {
                val row = (y.toLong() * sh / h).toInt() * sw
                for (x in 0 until w) {
                    val i = y * w + x
                    val s = row + (x.toLong() * sw / w).toInt()
                    out[i] = if (streak[s]) mixPixel(sorted[s], src.pixels[i], keep?.get(i) ?: 0f) else src.pixels[i]
                }
            }
        }
        return Image(w, h, out)
    }

    private fun sortable(tone: Image, keep: FloatArray?, i: Int, floor: Int): Boolean =
        lumaOf(tone.pixels[i]) >= floor && (keep == null || keep[i] < 0.5f)

    // ---- Helpers -----------------------------------------------------------

    /** Brightness 0..255 of a packed pixel. */
    private fun lumaOf(p: Int): Int = (red(p) * 54 + green(p) * 183 + blue(p) * 19) shr 8

    /** The brightness that a share [q] of the pixels stays below. */
    private fun brightnessAt(img: Image, q: Float): Int {
        val counts = IntArray(256)
        for (p in img.pixels) counts[lumaOf(p)]++
        val target = clamp01(q) * img.pixels.size
        var seen = 0
        for (v in 0..255) {
            seen += counts[v]
            if (seen > target) return v
        }
        return 255
    }

    /** Smooth noise in 0..1. */
    private fun noise(x: Float, y: Float, seed: Int): Float {
        val x0 = x.toInt()
        val y0 = y.toInt()
        val tx = smoothstep(0f, 1f, x - x0)
        val ty = smoothstep(0f, 1f, y - y0)
        return lerp(
            lerp(hash01(x0, y0, seed), hash01(x0 + 1, y0, seed), tx),
            lerp(hash01(x0, y0 + 1, seed), hash01(x0 + 1, y0 + 1, seed), tx),
            ty,
        )
    }
}
