package app.prismo.imagefx

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/** Checks the mask refinement and background blur on synthetic portraits with known outlines. */
class SegmentationTest {

    private val w = 320
    private val h = 240

    /** Head: an ellipse; hair: thin strands sticking up out of it, 1 px wide with 3 px gaps. */
    private fun isHead(x: Int, y: Int): Boolean {
        val dx = (x - 160) / 70f
        val dy = (y - 150) / 80f
        return dx * dx + dy * dy <= 1f
    }

    private fun isHair(x: Int, y: Int): Boolean = x in 110..210 && x % 4 == 0 && y in 50..90

    private fun truth(x: Int, y: Int) = isHead(x, y) || isHair(x, y)

    private fun portrait(): Image = Image(w, h, IntArray(w * h) { i ->
        val x = i % w
        val y = i / w
        when {
            isHead(x, y) -> rgb(225, 180, 150)
            isHair(x, y) -> rgb(240, 200, 120)
            // A slightly textured, cool background.
            else -> rgb(30 + (x * 40 / w), 60 + ((x xor y) and 15), 110 + y * 30 / h)
        }
    })

    /** What a segmentation model gives: the head without the strands, at low resolution and soft. */
    private fun coarseMask(): Mask {
        val mw = 40
        val mh = 30
        return Mask(mw, mh, FloatArray(mw * mh) { i ->
            val x = (i % mw + 0.5f) * w / mw
            val y = (i / mw + 0.5f) * h / mh
            val dx = (x - 160) / 74f
            val dy = (y - 148) / 84f
            clamp01((1.15f - kotlin.math.sqrt(dx * dx + dy * dy)) / 0.3f)
        })
    }

    /** Mean error against the true outline over the hair band and the head's edge. */
    private fun edgeError(m: FloatArray): Double {
        var sum = 0.0
        var n = 0
        for (y in 40..100) for (x in 100..220) {
            val t = if (truth(x, y)) 1f else 0f
            sum += abs(m[y * w + x] - t)
            n++
        }
        return sum / n
    }

    @Test
    fun refinedMaskFollowsHairStrands() {
        val img = portrait()
        val coarse = MaskRefine.resample(coarseMask(), w, h)
        val refined = MaskRefine.refine(img, coarseMask())
        val before = edgeError(coarse)
        val after = edgeError(refined)
        assertTrue(after < before * 0.7, "refinement did not help: $before -> $after")
        // Strands are picked up, and the gaps between them are not.
        val onStrand = (50..85).map { refined[it * w + 160] }.average()
        val inGap = (50..85).map { refined[it * w + 162] }.average()
        assertTrue(onStrand > inGap + 0.25, "strand $onStrand vs gap $inGap")
    }

    @Test
    fun refinedMaskKeepsConfidentAreas() {
        val img = portrait()
        val refined = MaskRefine.refine(img, coarseMask())
        assertTrue(refined[150 * w + 160] > 0.9f, "centre of the face dropped out")
        assertTrue(refined[10 * w + 10] < 0.1f, "background corner became person")
        assertTrue(refined.all { it in 0f..1f })
    }

    @Test
    fun backgroundBlurLeavesNoHaloAroundThePerson() {
        // A bright person on the left half, a dark background on the right.
        val img = Image(200, 100, IntArray(200 * 100) { i -> if (i % 200 < 100) rgb(250, 250, 250) else rgb(10, 10, 10) })
        val mask = Mask(20, 10, FloatArray(200) { i -> if (i % 20 < 10) 1f else 0f })
        val out = Effects.backgroundBlur(img, 1f, mask)
        val plain = Ops.blur(img, 1f * img.longEdge * 0.035f)
        // Just outside the person, a plain blur glows; the background-only blur stays dark.
        assertTrue(red(plain[103, 50]) > 40, "test setup: plain blur should glow here (${red(plain[103, 50])})")
        assertTrue(red(out[103, 50]) < 20, "halo next to the person: ${red(out[103, 50])}")
        // The person stays sharp and bright.
        assertTrue(red(out[90, 50]) > 240)
    }

    @Test
    fun boxMeanOfConstantIsConstant() {
        val m = MaskRefine.boxMean(FloatArray(50 * 40) { 0.3f }, 50, 40, 6)
        assertTrue(m.all { abs(it - 0.3f) < 1e-4f })
    }
}
