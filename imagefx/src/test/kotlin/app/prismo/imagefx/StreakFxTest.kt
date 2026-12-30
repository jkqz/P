package app.prismo.imagefx

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class StreakFxTest {

    /** Smooth colour waves with a bright disc, drawn from relative positions so any size shows the same picture. */
    private fun picture(w: Int, h: Int) = Image(w, h, IntArray(w * h) { i ->
        val x = (i % w + 0.5f) / w
        val y = (i / w + 0.5f) / h
        val disc = if ((x - 0.5f) * (x - 0.5f) + (y - 0.5f) * (y - 0.5f) < 0.04f) 90 else 0
        rgb((x * 150).toInt() + disc, (y * 150).toInt() + disc, (((x + y) * 4) % 1f * 120).toInt() + disc)
    })

    private fun difference(a: Image, b: Image): Double = a.pixels.indices.sumOf { i ->
        val p = a.pixels[i]
        val q = b.pixels[i]
        abs(red(p) - red(q)) + abs(green(p) - green(q)) + abs(blue(p) - blue(q))
    } / (a.pixels.size * 3.0)

    private fun variants(amount: Float) =
        MoshStyle.entries.map { EditSettings(datamosh = amount, moshStyle = it) } +
            SortDirection.entries.map { EditSettings(pixelSort = amount, sortDirection = it) }

    @Test
    fun everyVariantChangesThePhotoAndGrowsWithTheAmount() {
        val img = picture(320, 240)
        val seen = HashSet<List<Int>>()
        for (s in variants(1f)) {
            val full = Renderer.render(img, s, Analysis())
            assertTrue(full.pixels.all { (it ushr 24) == 0xFF }, "$s produced transparent pixels")
            assertTrue(seen.add(full.pixels.toList()), "$s looks like another variant")
            val light = Renderer.render(img, s.copy(datamosh = s.datamosh * 0.3f, pixelSort = s.pixelSort * 0.3f), Analysis())
            assertTrue(difference(img, light) > 0.0, "$s does nothing at a low amount")
            assertTrue(difference(img, full) > difference(img, light), "$s does not grow")
        }
    }

    @Test
    fun rendersAreRepeatable() {
        val img = picture(320, 240)
        for (s in variants(0.7f)) {
            assertTrue(Renderer.render(img, s, Analysis()).pixels contentEquals Renderer.render(img, s, Analysis()).pixels)
        }
    }

    @Test
    fun handlesTinyAndNarrowImages() {
        for ((w, h) in listOf(1 to 1, 1 to 300, 300 to 1, 7 to 5)) {
            for (s in variants(1f)) assertEquals(w * h, Renderer.render(picture(w, h), s, Analysis()).pixels.size)
        }
    }

    @Test
    fun pixelSortOnlyReordersPixelsAlongALine() {
        val img = picture(120, 90)
        val out = StreakFx.pixelSort(img, 1f, SortDirection.DOWN)
        assertNotEquals(img.pixels.toList(), out.pixels.toList())
        for (x in 0 until img.width) {
            assertEquals((0 until 90).map { img[x, it] }.sorted(), (0 until 90).map { out[x, it] }.sorted(), "column $x")
        }
    }

    @Test
    fun thePersonCanBeKeptClear() {
        val img = picture(320, 240)
        // The person fills the left half.
        val analysis = Analysis(personMask = Mask(32, 24, FloatArray(32 * 24) { i -> if (i % 32 < 16) 1f else 0f }))
        for (s in variants(1f)) {
            val out = Renderer.render(img, s.copy(streaksBackgroundOnly = true), analysis)
            val left = Ops.crop(img, 0, 0, 110, 240)
            val right = Ops.crop(img, 210, 0, 110, 240)
            assertTrue(difference(left, Ops.crop(out, 0, 0, 110, 240)) < 1.0, "$s touched the person")
            assertTrue(difference(right, Ops.crop(out, 210, 0, 110, 240)) > 1.0, "$s left the background alone")
        }
    }

    @Test
    fun theExportLooksLikeThePreview() {
        val preview = picture(1440, 1080)
        val export = picture(2880, 2160)
        for (s in variants(0.8f)) {
            val a = Ops.fit(Renderer.render(preview, s, Analysis()), 360)
            val b = Ops.fit(Renderer.render(export, s, Analysis()), 360)
            val change = difference(Ops.fit(preview, 360), a)
            assertTrue(difference(a, b) < change * 0.35, "$s: export differs by ${difference(a, b)}, effect is $change")
        }
    }
}
