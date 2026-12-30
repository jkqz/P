package app.prismo.imagefx

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class SensorAndRedrawTest {

    private fun flat(w: Int, h: Int, color: Int) = Image(w, h, IntArray(w * h) { color })

    /** Left to right from black to white. */
    private fun ramp(w: Int, h: Int) = Image(w, h, IntArray(w * h) { i ->
        val v = (i % w) * 255 / (w - 1)
        rgb(v, v, v)
    })

    private fun brightness(img: Image, x0: Int = 0, x1: Int = img.width): Double {
        var sum = 0.0
        for (y in 0 until img.height) for (x in x0 until x1) sum += green(img[x, y])
        return sum / ((x1 - x0) * img.height)
    }

    /** Position in the thermal palette: hot colours are bright and red, cold ones dark and blue. */
    private fun heat(p: Int) = red(p) + green(p) - blue(p) / 2

    @Test
    fun nightVisionMakesADarkPhotoReadableInGreen() {
        // A night photo: everything below 20% brightness.
        val dark = Image(100, 60, IntArray(6000) { i -> (i % 100 / 2).let { rgb(it, it, it) } })
        val out = SensorFx.grade(dark, Look.NIGHT_VISION, 1f, null)
        assertTrue(brightness(out) > brightness(dark) * 3)
        assertTrue(out.pixels.all { green(it) >= red(it) && green(it) >= blue(it) })
        assertTrue(green(out[90, 30]) > green(out[10, 30]) + 60, "the picture lost its contrast")
    }

    @Test
    fun thermalShowsPeopleHotterThanTheirSurroundings() {
        // One even grey, so only the detected person can make a difference.
        val img = flat(80, 60, rgb(128, 128, 128))
        val mask = Mask(80, 60, FloatArray(4800) { i -> if (i % 80 < 40) 1f else 0f })
        val out = SensorFx.grade(img, Look.THERMAL, 1f, mask)
        assertTrue(heat(out[15, 30]) > heat(out[65, 30]) + 100)
        // Without a person, light still gives a full range of heat.
        val plain = SensorFx.grade(ramp(80, 60), Look.THERMAL, 1f, null)
        assertTrue(heat(plain[75, 30]) > heat(plain[5, 30]) + 200)
    }

    @Test
    fun thermalFollowsTheCorrectedPersonInTheLivePreview() {
        val img = ramp(80, 60)
        val cache = RenderCache()
        val s = EditSettings(look = Look.THERMAL)
        val without = cache.render(img, s, Analysis())
        val with = cache.render(img, s, Analysis(personMask = Mask(2, 1, floatArrayOf(1f, 0f))))
        assertNotEquals(without.pixels.toList(), with.pixels.toList())
    }

    @Test
    fun lookStrengthBlendsTheSensorLooks() {
        val img = ramp(80, 60)
        for (look in listOf(Look.NIGHT_VISION, Look.THERMAL)) {
            assertTrue(SensorFx.grade(img, look, 0f, null) === img)
            val full = SensorFx.grade(img, look, 1f, null)
            val half = SensorFx.grade(img, look, 0.5f, null)
            for (i in img.pixels.indices) {
                assertTrue(abs(green(half.pixels[i]) - (green(img.pixels[i]) + green(full.pixels[i])) / 2) <= 2)
            }
        }
    }

    @Test
    fun gogglesKeepTheCentreAndBlackenTheCorners() {
        val out = RetroFx.frame(flat(160, 90, rgb(200, 200, 200)), FrameStyle.GOGGLES)
        assertEquals(rgb(200, 200, 200), out[80, 45])
        for ((x, y) in listOf(0 to 0, 159 to 0, 0 to 89, 159 to 89)) assertEquals(rgb(0, 0, 0), out[x, y])
    }

    @Test
    fun redrawKeepsSizeAndLightAndDark() {
        for ((w, h) in listOf(400 to 300, 300 to 400, 97 to 61, 5 to 3, 1 to 1)) for (style in RedrawStyle.entries) {
            for (size in listOf(0f, 1f)) {
                val img = if (w > 1) ramp(w, h) else flat(1, 1, rgb(90, 90, 90))
                val out = RedrawFx.redraw(img, style, size)
                assertEquals(w to h, out.width to out.height, "$style")
                assertTrue(out.pixels.all { (it ushr 24) == 0xFF })
                if (w >= 97) {
                    assertTrue(brightness(out, w * 3 / 4, w) > brightness(out, 0, w / 4) + 40, "$style lost the picture")
                }
            }
        }
    }

    @Test
    fun printDotsCoverAsMuchPaperAsTheToneNeeds() {
        // Colour dots on an even grey print about the same grey overall, in both light and dark tones.
        for (v in listOf(60, 128, 200)) {
            val out = RedrawFx.redraw(flat(300, 300, rgb(v, v, v)), RedrawStyle.COLOUR_DOTS, 0.5f)
            assertTrue(abs(brightness(out) - v) < 30, "grey $v printed as ${brightness(out)}")
        }
    }

    @Test
    fun asciiCarriesThePhotosColours() {
        val out = RedrawFx.redraw(flat(200, 200, rgb(200, 40, 40)), RedrawStyle.ASCII, 0.4f)
        val r = out.pixels.sumOf { red(it) }
        val b = out.pixels.sumOf { blue(it) }
        assertTrue(r > b * 2)
    }

    @Test
    fun marksScaleWithThePhoto() {
        // The preview is a smaller copy of the export, so shrinking the export should give about the preview.
        val big = ramp(1200, 900)
        for (style in RedrawStyle.entries.filter { it != RedrawStyle.OFF }) {
            val export = Ops.resize(Ops.downsample(RedrawFx.redraw(big, style, 1f), 2), 600, 450)
            val preview = RedrawFx.redraw(Ops.downsample(big, 2), style, 1f)
            val diff = export.pixels.indices.sumOf { abs(green(export.pixels[it]) - green(preview.pixels[it])) } / 270000.0
            assertTrue(diff < 20, "$style differs by $diff")
        }
    }

    @Test
    fun redrawIsSavedWithYourLooks() {
        val s = EditSettings(redraw = RedrawStyle.NEWSPRINT, redrawSize = 0.7f)
        val back = SettingsCodec.decode(SettingsCodec.encode(s))
        assertEquals(RedrawStyle.NEWSPRINT, back.redraw)
        assertEquals(0.7f, back.redrawSize)
    }
}
