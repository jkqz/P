package app.prismo.imagefx

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Adjustments, privacy choices, the cutout brush and text. */
class ToolsTest {

    private fun ramp(w: Int = 256, h: Int = 32) = Image(w, h, IntArray(w * h) { i -> (i % w * 255 / (w - 1)).let { rgb(it, it, it) } })

    private fun noise(w: Int, h: Int) = Image(w, h, IntArray(w * h) { i ->
        rgb((hash01(i % w, i / w, 1) * 255).toInt(), (hash01(i % w, i / w, 2) * 255).toInt(), (hash01(i % w, i / w, 3) * 255).toInt())
    })

    private fun changed(a: Image, b: Image, x: Int, y: Int) = a[x, y] != b[x, y]

    @Test
    fun neutralAdjustmentsChangeNothing() {
        val img = ramp()
        assertSame(img, Adjust.apply(img, EditSettings()))
    }

    @Test
    fun adjustmentsMoveTheRightTones() {
        val img = ramp()
        val shadows = Adjust.apply(img, EditSettings(shadows = 1f))
        assertTrue(red(shadows[50, 5]) - 50 > 12, "Shadows lift dark tones")
        assertTrue(abs(red(shadows[235, 5]) - 235) <= 2, "Shadows leave bright tones alone")
        val highlights = Adjust.apply(img, EditSettings(highlights = -1f))
        assertTrue(205 - red(highlights[205, 5]) > 12)
        assertTrue(abs(red(highlights[20, 5]) - 20) <= 2)
        val warm = Adjust.apply(img, EditSettings(warmth = 1f))
        assertTrue(red(warm[128, 5]) > blue(warm[128, 5]))
        val grey = Adjust.apply(noise(32, 32), EditSettings(saturation = -1f))
        assertTrue(grey.pixels.all { abs(red(it) - blue(it)) <= 1 && abs(red(it) - green(it)) <= 1 })
    }

    @Test
    fun toneSlidersNeverInvertBrightness() {
        val img = ramp()
        for (v in listOf(-1f, 1f)) {
            val cases = listOf(
                EditSettings(exposure = v), EditSettings(contrast = v), EditSettings(highlights = v),
                EditSettings(shadows = v), EditSettings(highlights = v, shadows = -v),
            )
            for (s in cases) {
                val out = Adjust.apply(img, s)
                for (x in 1 until 256) assertTrue(green(out[x, 3]) >= green(out[x - 1, 3]), "Reversed at $x for $v in $s")
            }
        }
    }

    @Test
    fun adjustmentsSurviveALookChangeAndIntensity() {
        val s = EditSettings(exposure = -0.4f, texts = listOf(TextLayer("hi"))).withLook(Look.CYBERPUNK)
        assertEquals(-0.4f, s.exposure)
        assertEquals(-0.4f, s.withLookIntensity(0.3f).exposure)
        assertEquals(1, s.texts.size)
        assertEquals(-0.4f, SettingsCodec.decode(SettingsCodec.encode(s)).exposure)
    }

    @Test
    fun onlyChosenFacesAreHidden() {
        val img = noise(120, 80)
        val analysis = Analysis(faces = listOf(Box(0.1f, 0.3f, 0.3f, 0.6f), Box(0.7f, 0.3f, 0.9f, 0.6f)))
        for (mode in FacePrivacy.entries.filter { it != FacePrivacy.OFF }) {
            val out = GeometryOps.render(img, EditSettings(facePrivacy = mode, visibleFaces = setOf(0)), analysis)
            assertTrue(!changed(img, out, 24, 36), "$mode hid a face that should stay visible")
            assertTrue(changed(img, out, 96, 36), "$mode did not hide the other face")
        }
    }

    @Test
    fun drawnAreasAreHiddenToTheirCorners() {
        val img = noise(200, 100)
        val area = Box(0.25f, 0.2f, 0.5f, 0.6f)
        for (mode in FacePrivacy.entries.filter { it != FacePrivacy.OFF }) {
            val out = GeometryOps.render(img, EditSettings(facePrivacy = mode, hiddenAreas = listOf(area)), Analysis())
            for (y in 20 until 60) for (x in 50 until 100) {
                // One pixel in a random picture may match by chance; a patch of four can't.
                val any = (0..1).any { dx -> (0..1).any { dy -> changed(img, out, minOf(x + dx, 99), minOf(y + dy, 59)) } }
                assertTrue(any, "$mode left ($x, $y) readable")
            }
            assertTrue(!changed(img, out, 45, 40) && !changed(img, out, 105, 40), "$mode spilled out of the box")
        }
    }

    @Test
    fun boxesMapBetweenPhotoAndCrop() {
        val g = Geometry(quarterTurns = 1, flipH = true, crop = Box(0.1f, 0.2f, 0.9f, 0.8f))
        val box = Box(0.3f, 0.4f, 0.5f, 0.6f)
        val back = assertNotNull(GeometryOps.toOutput(assertNotNull(GeometryOps.toSource(box, g, 400, 300)), g, 400, 300))
        assertEquals(box.left, back.left, 0.01f)
        assertEquals(box.bottom, back.bottom, 0.01f)
        val p = GeometryOps.toSource(listOf(0.3f, 0.4f), g, 400, 300)
        val src = assertNotNull(GeometryOps.toSource(box, g, 400, 300))
        assertTrue(abs(p[0] - src.left) < 0.01f || abs(p[0] - src.right) < 0.01f)
    }

    @Test
    fun brushAddsAndRemovesThePerson() {
        val half = Mask(20, 10, FloatArray(200) { i -> if (i % 20 < 10) 1f else 0f })
        fun at(m: Mask, x: Float, y: Float) = m.values[(y * m.height).toInt() * m.width + (x * m.width).toInt()]
        val add = MaskStroke(listOf(0.7f, 0.5f, 0.9f, 0.5f), 0.05f, add = true)
        val erase = MaskStroke(listOf(0.2f, 0.5f), 0.05f, add = false)
        val m = assertNotNull(MaskBrush.apply(half, listOf(add, erase), 400, 200))
        assertTrue(at(m, 0.8f, 0.5f) > 0.95f, "Between the two points of a stroke")
        assertTrue(at(m, 0.2f, 0.5f) < 0.05f, "A single tap erases")
        assertTrue(at(m, 0.1f, 0.1f) > 0.95f && at(m, 0.95f, 0.1f) < 0.05f, "The rest is untouched")
        // No person was found: painting creates one, erasing has nothing to work on.
        assertTrue(at(assertNotNull(MaskBrush.apply(null, listOf(add), 400, 200)), 0.8f, 0.5f) > 0.95f)
        assertNull(MaskBrush.apply(null, listOf(erase), 400, 200))
        assertSame(half, MaskBrush.apply(half, emptyList(), 400, 200))
    }

    @Test
    fun paintedPersonStaysSharp() {
        val img = noise(160, 120)
        val stroke = MaskStroke(listOf(0.5f, 0.2f, 0.5f, 0.8f), 0.12f, add = true)
        val out = GeometryOps.render(img, EditSettings(backgroundBlur = 0.8f, maskStrokes = listOf(stroke)), Analysis())
        assertEquals(img[80, 60], out[80, 60])
        assertTrue(changed(img, out, 10, 60))
    }

    /** Stands in for real fonts: a solid bar. */
    private val bar = TextRasterizer { layer, w, h ->
        val em = layer.emPixels(w, h).toInt()
        val pw = em * 3
        TextPatch((layer.x * w).toInt() - pw / 2, (layer.y * h).toInt() - em / 2, pw, em, FloatArray(pw * em) { 1f }, pw.toFloat(), em.toFloat())
    }

    @Test
    fun everyTextStyleDrawsAndClipsAtTheEdges() {
        val img = Image(200, 150, IntArray(200 * 150) { rgb(60, 60, 60) })
        for (style in TextStyle.entries) {
            val out = TextFx.render(img, listOf(TextLayer("x", style = style)), bar)
            assertTrue(!(out.pixels contentEquals img.pixels), "$style drew nothing")
            assertTrue(out.pixels.all { (it ushr 24) == 0xFF })
            assertEquals(img[0, 0], out[0, 0], "$style reached the far corner")
            for ((x, y) in listOf(0f to 0f, 1f to 1f, -0.5f to 0.5f, 0.5f to 1.6f)) {
                TextFx.render(img, listOf(TextLayer("x", x = x, y = y, rotation = 30f, style = style, size = 0.6f)), bar)
            }
        }
        assertSame(img, TextFx.render(img, emptyList(), bar))
    }

    @Test
    fun movingTextOnlyRedrawsTheText() {
        val img = noise(80, 60)
        val renderer = PhotoRenderer(bar)
        val s = EditSettings(backgroundBlur = 0.4f, texts = listOf(TextLayer("x")))
        renderer.render(img, s, Analysis())
        renderer.render(img, s.copy(texts = listOf(TextLayer("x", x = 0.2f))), Analysis())
        assertEquals(1, renderer.lastRunStages)
    }

    @Test
    fun anEditForAnotherPhotoDropsWhatWasPlacedByHand() {
        val s = EditSettings(
            facePrivacy = FacePrivacy.BLOCK, visibleFaces = setOf(1), hiddenAreas = listOf(Box(0f, 0f, 1f, 1f)),
            maskStrokes = listOf(MaskStroke(listOf(0f, 0f), 0.1f, true)), flareX = 0.2f, flareY = 0.2f,
            geometry = Geometry(quarterTurns = 1), texts = listOf(TextLayer("caption")), grain = 0.4f,
        )
        val other = s.forAnotherPhoto()
        assertEquals(EditSettings(facePrivacy = FacePrivacy.BLOCK, texts = s.texts, grain = 0.4f), other)
        assertEquals(EditSettings(
            geometry = s.geometry, visibleFaces = s.visibleFaces, hiddenAreas = s.hiddenAreas, maskStrokes = s.maskStrokes,
        ), s.cleared())
    }
}
