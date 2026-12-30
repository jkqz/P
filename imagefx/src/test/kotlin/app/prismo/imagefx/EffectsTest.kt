package app.prismo.imagefx

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class EffectsTest {

    /** A 64x48 test card: a horizontal grey ramp with a bright square in the middle. */
    private fun testCard(w: Int = 64, h: Int = 48): Image = Image(w, h, IntArray(w * h) { i ->
        val x = i % w
        val y = i / w
        if (x in 24..39 && y in 16..31) rgb(250, 240, 230) else rgb(x * 4, (x * 3) % 256, 255 - x * 4)
    })

    private fun meanAbsDiff(a: Image, b: Image, x0: Int, y0: Int, x1: Int, y1: Int): Double {
        var sum = 0.0
        var n = 0
        for (y in y0 until y1) for (x in x0 until x1) {
            val p = a[x, y]
            val q = b[x, y]
            sum += abs(red(p) - red(q)) + abs(green(p) - green(q)) + abs(blue(p) - blue(q))
            n++
        }
        return sum / n
    }

    @Test
    fun blurOfFlatImageIsUnchanged() {
        val flat = Image(40, 30, IntArray(1200) { rgb(120, 60, 200) })
        val out = Ops.blur(flat, 12f)
        assertTrue(out.pixels.all { abs(red(it) - 120) <= 1 && abs(green(it) - 60) <= 1 && abs(blue(it) - 200) <= 1 })
    }

    @Test
    fun blurSoftensEdges() {
        val img = testCard()
        val out = Ops.blur(img, 6f)
        // Just outside the bright square should now be brighter than before.
        assertTrue(red(out[22, 24]) > red(img[22, 24]))
    }

    @Test
    fun noneLookIsIdentity() {
        val img = testCard()
        val out = Renderer.render(img, EditSettings(), Analysis())
        assertTrue(img.pixels contentEquals out.pixels)
    }

    @Test
    fun everyLookChangesTheImageAndStaysOpaque() {
        val img = testCard()
        for (look in Look.entries.filter { it != Look.NONE }) {
            val out = Effects.grade(img, look, 1f)
            assertNotEquals(img.pixels.toList(), out.pixels.toList(), "$look changed nothing")
            assertTrue(out.pixels.all { (it ushr 24) == 0xFF }, "$look produced transparent pixels")
        }
    }

    @Test
    fun noirIsMonochrome() {
        val out = Effects.grade(testCard(), Look.NOIR, 1f)
        assertTrue(out.pixels.all { abs(red(it) - green(it)) <= 6 && abs(green(it) - blue(it)) <= 8 })
    }

    @Test
    fun lutMatchesDirectGrade() {
        val lut = Lut3D.of(Look.CINEMATIC)
        val direct = FloatArray(3)
        val viaLut = FloatArray(3)
        for (v in listOf(0, 37, 128, 200, 255)) {
            val p = rgb(v, 255 - v, v / 2)
            Look.CINEMATIC.grade(red(p) / 255f, green(p) / 255f, blue(p) / 255f, direct)
            lut.map(p, viaLut)
            for (c in 0..2) assertEquals(direct[c], viaLut[c], 0.02f)
        }
    }

    @Test
    fun facePrivacyOnlyTouchesTheFace() {
        val img = testCard()
        val face = Box.fromPixels(26f, 18f, 38f, 30f, img.width, img.height)
        for (mode in listOf(FacePrivacy.BLUR, FacePrivacy.PIXELATE)) {
            val out = Effects.facePrivacy(img, listOf(face), mode, 1f)
            // Far corner is untouched.
            assertEquals(meanAbsDiff(img, out, 0, 0, 8, 8), 0.0, "$mode touched the corner")
            // The face region is changed.
            assertTrue(meanAbsDiff(img, out, 22, 14, 42, 34) > 1.0, "$mode left the face as is")
        }
    }

    @Test
    fun backgroundBlurKeepsMaskedPersonSharp() {
        val img = testCard()
        // Person covers the left half.
        val mask = Mask(8, 6, FloatArray(48) { i -> if (i % 8 < 4) 1f else 0f })
        val out = Effects.backgroundBlur(img, 1f, mask)
        val personChange = meanAbsDiff(img, out, 0, 0, 24, 48)
        val backgroundChange = meanAbsDiff(img, out, 40, 0, 64, 48)
        assertTrue(backgroundChange > personChange * 3, "person $personChange vs background $backgroundChange")
    }

    @Test
    fun letterboxAddsBlackBars() {
        val out = Effects.letterbox(Image(239, 160, IntArray(239 * 160) { rgb(200, 200, 200) }))
        assertEquals(rgb(0, 0, 0), out[100, 0])
        assertEquals(rgb(0, 0, 0), out[100, 159])
        assertEquals(rgb(200, 200, 200), out[100, 80])
    }

    @Test
    fun grainIsStableBetweenRenders() {
        val img = testCard()
        assertTrue(Effects.grain(img, 0.8f).pixels contentEquals Effects.grain(img, 0.8f).pixels)
    }

    @Test
    fun fitKeepsAspectRatio() {
        val out = Ops.fit(Image(4000, 3000), 1000)
        assertEquals(1000, out.width)
        assertEquals(750, out.height)
    }

    @Test
    fun fullPresetStackRuns() {
        val img = testCard()
        val face = Box(0.4f, 0.3f, 0.6f, 0.6f)
        val mask = Mask(4, 4, FloatArray(16) { 0.5f })
        for (look in Look.entries) {
            val settings = EditSettings(facePrivacy = FacePrivacy.PIXELATE, backgroundBlur = 0.5f).withLook(look)
            val out = Renderer.render(img, settings, Analysis(listOf(face), mask))
            assertEquals(img.width, out.width)
            assertEquals(img.height, out.height)
        }
    }

    @Test
    fun motionBlurOnlySmearsAlongItsDirection() {
        // Vertical stripes: a horizontal blur averages them, a vertical blur leaves them.
        val stripes = Image(64, 64, IntArray(64 * 64) { i -> if ((i % 64) / 4 % 2 == 0) rgb(255, 255, 255) else rgb(0, 0, 0) })
        val horizontal = LensFx.motion(stripes, 16f, 0f)
        val vertical = LensFx.motion(stripes, 16f, 0.5f)
        assertTrue(meanAbsDiff(stripes, horizontal, 8, 8, 56, 56) > 100)
        assertTrue(meanAbsDiff(stripes, vertical, 8, 8, 56, 56) < 5)
    }

    @Test
    fun zoomBlurLeavesTheCentreAlone() {
        val img = testCard()
        val out = LensFx.zoom(img, 0.3f, 0.5f, 0.5f)
        assertTrue(meanAbsDiff(img, out, 31, 23, 33, 25) < meanAbsDiff(img, out, 0, 0, 10, 10))
    }

    @Test
    fun flareBrightensAroundItsSource() {
        val dark = Image(120, 80, IntArray(120 * 80) { rgb(20, 20, 30) })
        for (style in FlareStyle.entries.filter { it != FlareStyle.OFF }) {
            val out = LightFx.lensFlare(dark, style, 1f, 0.25f, 0.25f)
            assertTrue(red(out[30, 20]) > 150, "$style source is not bright")
            assertTrue(red(out[30, 20]) > red(out[110, 75]), "$style is not centred on its source")
        }
    }

    @Test
    fun brightestSpotFindsTheLight() {
        val img = Image(100, 100, IntArray(100 * 100) { i ->
            val x = i % 100
            val y = i / 100
            if (x in 10..25 && y in 60..75) rgb(255, 255, 255) else rgb(40, 40, 40)
        })
        val (x, y) = LightFx.brightestSpot(img)
        assertTrue(x in 0.05f..0.3f && y in 0.55f..0.8f, "found ($x, $y)")
    }

    @Test
    fun lightEffectsOnlyBrighten() {
        val img = testCard()
        for (out in listOf(LightFx.lightLeak(img, 1f), LightFx.halation(img, 1f), LightFx.holographic(img, 1f))) {
            for (i in img.pixels.indices) {
                assertTrue(red(out.pixels[i]) >= red(img.pixels[i]) && blue(out.pixels[i]) >= blue(img.pixels[i]))
            }
        }
    }

    @Test
    fun glitchAndPrismKeepSize() {
        val img = testCard()
        assertNotEquals(img.pixels.toList(), MotionFx.glitch(img, 1f).pixels.toList())
        assertNotEquals(img.pixels.toList(), MotionFx.prism(img, 1f).pixels.toList())
    }

    @Test
    fun dreamyLightEffectsOnlyBrighten() {
        val img = testCard()
        val mask = Mask(8, 6, FloatArray(48) { i -> if (i % 8 < 4) 1f else 0f })
        val outs = listOf(CreativeFx.sparkle(img, 1f), CreativeFx.bokeh(img, 1f, mask), CreativeFx.echo(img, 1f))
        for (out in outs) {
            for (i in img.pixels.indices) {
                assertTrue(green(out.pixels[i]) >= green(img.pixels[i]) - 1)
            }
            assertNotEquals(img.pixels.toList(), out.pixels.toList())
        }
    }

    @Test
    fun colourPopKeepsThePersonAndTonesTheBackground() {
        val img = testCard()
        // Person covers the left half.
        val mask = Mask(8, 6, FloatArray(48) { i -> if (i % 8 < 4) 1f else 0f })
        val out = CreativeFx.duotone(img, Duotone.MONO, 1f, mask, backgroundOnly = true)
        assertTrue(meanAbsDiff(img, out, 0, 0, 20, 48) < 1.0, "the person was recoloured")
        for (y in 0 until 48) for (x in 44 until 64) {
            val p = out[x, y]
            assertTrue(abs(red(p) - green(p)) <= 8 && abs(green(p) - blue(p)) <= 8, "background is not mono")
        }
    }

    @Test
    fun duotoneShowsBothColoursInDarkNormalAndBrightPhotos() {
        fun distance(a: Int, b: Int) = abs(red(a) - red(b)) + abs(green(a) - green(b)) + abs(blue(a) - blue(b))
        for ((from, to) in listOf(5 to 90, 0 to 255, 150 to 250)) {
            val photo = Image(200, 20, IntArray(200 * 20) { i -> (from + (to - from) * (i % 200) / 199).let { rgb(it, it, it) } })
            for (style in Duotone.entries - Duotone.OFF - Duotone.MONO) {
                val out = CreativeFx.duotone(photo, style, 1f, null, backgroundOnly = false)
                val nearDark = out.pixels.count { distance(it, style.dark) < distance(it, style.light) }
                val share = nearDark / out.pixels.size.toFloat()
                assertTrue(share in 0.3f..0.7f, "$style on $from..$to is $share shadow colour")
            }
        }
    }

    @Test
    fun duotoneInksAreTwoDifferentStrongColours() {
        for (style in Duotone.entries - Duotone.OFF - Duotone.MONO) {
            val dark = intArrayOf(red(style.dark), green(style.dark), blue(style.dark))
            assertTrue(dark.max() >= 140, "$style shadows are nearly black")
            assertTrue(dark.max() - dark.min() >= 120, "$style shadows are nearly grey")
            fun l(p: Int) = luma(red(p) / 255f, green(p) / 255f, blue(p) / 255f)
            assertTrue(l(style.light) - l(style.dark) > 0.35f, "$style colours are too close in brightness")
        }
    }

    @Test
    fun rainAndVhsChangeThePhotoAndKeepItsSize() {
        val img = testCard(200, 150)
        for (out in listOf(CreativeFx.rain(img, 1f), RetroFx.vhs(img, 1f))) {
            assertEquals(img.width, out.width)
            assertEquals(img.height, out.height)
            assertTrue(meanAbsDiff(img, out, 0, 0, 200, 150) > 2.0)
        }
    }

    @Test
    fun dateStampsPrintInTheBottomRight() {
        val dark = Image(300, 200, IntArray(300 * 200) { rgb(10, 10, 10) })
        val date = StampDate(2026, 12, 20, 15, 20)
        val film = RetroFx.dateStamp(dark, DateStamp.FILM, date)
        val camcorder = RetroFx.dateStamp(dark, DateStamp.CAMCORDER, date)
        // Film imprint is orange, camcorder text is white, and both sit bottom right.
        assertTrue(film.pixels.withIndex().any { (i, p) -> i % 300 > 150 && i / 300 > 100 && red(p) > 200 && blue(p) < 120 })
        assertTrue(camcorder.pixels.withIndex().any { (i, p) -> i % 300 > 150 && i / 300 > 100 && blue(p) > 200 })
        assertTrue(film.pixels.withIndex().none { (i, p) -> i / 300 < 80 && red(p) > 40 })
    }

    @Test
    fun framesKeepTheSizeAndDrawTheirBorder() {
        val grey = Image(120, 180, IntArray(120 * 180) { rgb(128, 128, 128) })
        val landscape = Image(180, 120, IntArray(180 * 120) { rgb(128, 128, 128) })
        for (style in FrameStyle.entries) {
            for (img in listOf(grey, landscape)) {
                val out = RetroFx.frame(img, style)
                assertEquals(img.width, out.width, "$style changed the width")
                assertEquals(img.height, out.height, "$style changed the height")
            }
        }
        assertTrue(red(RetroFx.frame(grey, FrameStyle.INSTANT)[60, 175]) > 220, "instant chin is not white")
        // The film strip's edge is film base or a lit sprocket hole, never the photo.
        assertTrue(RetroFx.frame(grey, FrameStyle.FILM_STRIP).let { f -> (0 until 180).all { y -> red(f[2, y]) != 128 } })
        assertTrue(RetroFx.frame(landscape, FrameStyle.FILM_STRIP).let { f -> (0 until 180).all { x -> red(f[x, 2]) != 128 } })
    }

    @Test
    fun rotationsRoundTrip() {
        val img = testCard()
        assertTrue(img.pixels contentEquals RetroFx.rotateCcw(RetroFx.rotateCw(img)).pixels)
    }
}
