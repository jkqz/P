package app.prismo.imagefx

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EditingTest {

    /** Each pixel encodes its own position, so a transform can be checked pixel by pixel. */
    private fun coords(w: Int, h: Int) = Image(w, h, IntArray(w * h) { i -> rgb(i % w, i / w, 0) })

    private fun pos(p: Int) = red(p) to green(p)

    @Test
    fun identityGeometryReturnsTheSameImage() {
        val img = coords(8, 6)
        assertTrue(GeometryOps.apply(img, Geometry()) === img)
    }

    @Test
    fun quarterTurnsMovePixelsWhereExpected() {
        val img = coords(8, 6)
        val cw = GeometryOps.apply(img, Geometry().rotatedClockwise())
        assertEquals(6, cw.width)
        assertEquals(8, cw.height)
        // Turning clockwise brings the bottom-left corner to the top-left.
        assertEquals(0 to 5, pos(cw[0, 0]))
        assertEquals(0 to 0, pos(cw[5, 0]))
        val ccw = GeometryOps.apply(img, Geometry().rotatedCounterClockwise())
        assertEquals(7 to 0, pos(ccw[0, 0]))
        val half = GeometryOps.apply(img, Geometry().rotatedClockwise().rotatedClockwise())
        assertEquals(7 to 5, pos(half[0, 0]))
        val back = Geometry().rotatedClockwise().rotatedCounterClockwise()
        assertTrue(back.isIdentity)
    }

    @Test
    fun flipMirrorsLeftToRight() {
        val img = coords(8, 6)
        val out = GeometryOps.apply(img, Geometry().flipped())
        assertEquals(7 to 2, pos(out[0, 2]))
        assertTrue(Geometry().flipped().flipped().isIdentity)
    }

    @Test
    fun cropKeepsTheChosenRegion() {
        val img = coords(10, 10)
        val g = Geometry(crop = Box(0.2f, 0.3f, 0.7f, 0.9f))
        val out = GeometryOps.apply(img, g)
        assertEquals(5, out.width)
        assertEquals(6, out.height)
        assertEquals(2 to 3, pos(out[0, 0]))
        assertEquals(6 to 8, pos(out[4, 5]))
    }

    @Test
    fun cropFollowsTheRotation() {
        // Crop the top-left quarter, then turn: the same pixels must remain.
        val img = coords(8, 8)
        val g = Geometry(crop = Box(0f, 0f, 0.5f, 0.5f)).rotatedClockwise()
        val out = GeometryOps.apply(img, g)
        val seen = out.pixels.map(::pos).toSet()
        assertTrue(seen.all { (x, y) -> x < 4 && y < 4 }, "Saw $seen")
    }

    @Test
    fun straightenNeverShowsEmptyCorners() {
        val img = coords(40, 30)
        val out = GeometryOps.apply(img, Geometry(straighten = 12f))
        assertEquals(40, out.width)
        // The output corners must map to points inside the photo, so nothing outside it shows.
        val m = Geometry(straighten = 12f).outputToSource(40, 30)
        for ((x, y) in listOf(0f to 0f, 40f to 0f, 0f to 30f, 40f to 30f)) {
            val sx = m.mapX(x, y)
            val sy = m.mapY(x, y)
            assertTrue(sx in -0.01f..40.01f && sy in -0.01f..30.01f, "Corner $x,$y maps to $sx,$sy")
        }
        // And the picture is really tilted: the top edge does not come from one source row.
        assertTrue(abs(m.mapY(0f, 0f) - m.mapY(40f, 0f)) > 5f)
        assertTrue(Geometry.coverScale(40f, 30f, 12f) > 1f)
    }

    @Test
    fun facesAndMaskFollowTheGeometry() {
        val face = Box(0.1f, 0.1f, 0.3f, 0.3f)
        val mask = Mask(10, 10, FloatArray(100) { i -> if (i % 10 < 5) 1f else 0f })
        val analysis = Analysis(listOf(face), mask)
        val turned = GeometryOps.apply(analysis, Geometry().rotatedClockwise(), 100, 100)
        val f = turned.faces.single()
        // Top-left turns into top-right.
        assertTrue(abs(f.left - 0.7f) < 0.02f && abs(f.top - 0.1f) < 0.02f, "Face at $f")
        val m = assertNotNull(turned.personMask)
        // The left half of the photo is now the top half.
        assertTrue(m.values[1 * m.width + 5] > 0.9f)
        assertTrue(m.values[8 * m.width + 5] < 0.1f)

        val cropped = GeometryOps.apply(analysis, Geometry(crop = Box(0.5f, 0.5f, 1f, 1f)), 100, 100)
        assertTrue(cropped.faces.isEmpty(), "A face outside the crop is dropped")
    }

    @Test
    fun aspectRatioGivesTheLargestCentredCrop() {
        val g = Geometry().withAspect(AspectRatio.SQUARE, 400, 300)
        assertEquals(0.75f, g.crop.width, 1e-4f)
        assertEquals(1f, g.crop.height, 1e-4f)
        assertEquals(300 to 300, g.outputSize(400, 300))
        val story = Geometry().withAspect(AspectRatio.STORY, 400, 300).outputSize(400, 300)
        assertEquals(9f / 16f, story.first.toFloat() / story.second, 0.01f)
    }

    @Test
    fun cropResizeKeepsRatioAndStaysInside() {
        val start = Box(0.2f, 0.2f, 0.8f, 0.8f)
        val free = CropMath.resize(start, CropMath.Corner.BOTTOM_RIGHT, 0.5f, -0.1f, null)
        assertEquals(1f, free.right, 1e-4f)
        assertEquals(0.7f, free.bottom, 1e-4f)
        val locked = CropMath.resize(start, CropMath.Corner.TOP_LEFT, -0.5f, 0.1f, 1f)
        assertEquals(locked.width, locked.height, 1e-4f)
        assertEquals(0.8f, locked.right, 1e-4f)
        assertTrue(locked.left >= 0f)
        val tiny = CropMath.resize(start, CropMath.Corner.TOP_LEFT, 0.9f, 0.9f, null)
        assertTrue(tiny.width >= CropMath.MIN_SIZE - 1e-4f)
        val moved = CropMath.move(start, 0.5f, -0.5f)
        assertEquals(0.4f, moved.left, 1e-4f)
        assertEquals(0f, moved.top, 1e-4f)
        assertEquals(1f, moved.right, 1e-4f)
    }

    @Test
    fun historyUndoesAndRedoes() {
        val h = History(0)
        assertFalse(h.push(0))
        h.push(1); h.push(2)
        assertEquals(1, h.undo())
        assertEquals(0, h.undo())
        assertNull(h.undo())
        assertEquals(1, h.redo())
        h.push(5)
        assertFalse(h.canRedo)
        assertEquals(1, h.undo())
        val bounded = History(0, limit = 3)
        (1..10).forEach { bounded.push(it) }
        var steps = 0
        while (bounded.undo() != null) steps++
        assertEquals(3, steps)
    }

    @Test
    fun settingsSurviveEncoding() {
        val s = EditSettings().withLook(Look.CYBERPUNK).copy(
            grain = 0.33f, flareX = 0.25f, letterbox = true, facePrivacy = FacePrivacy.PIXELATE,
        )
        val back = SettingsCodec.decode(SettingsCodec.encode(s))
        assertEquals(s, back)
        // Garbage and unknown keys are ignored.
        val partial = SettingsCodec.decode("grain=0.5\nnonsense=1\nlook=NOT_A_LOOK\nvignette=abc")
        assertEquals(EditSettings(grain = 0.5f), partial)
    }

    @Test
    fun presetsKeepPhotoSpecificSettings() {
        val preset = Preset("Mine", EditSettings().withLook(Look.NOIR).copy(facePrivacy = FacePrivacy.BLUR, flareX = 0.9f))
        val current = EditSettings(geometry = Geometry(quarterTurns = 1), flareX = 0.1f)
        val applied = preset.applyTo(current)
        assertEquals(Look.NOIR, applied.look)
        assertEquals(FacePrivacy.OFF, applied.facePrivacy)
        assertEquals(0.1f, applied.flareX)
        assertEquals(1, applied.geometry.quarterTurns)
    }

    @Test
    fun lookIntensityScalesTheWholeLook() {
        val full = EditSettings().withLook(Look.CINEMATIC)
        val half = full.withLookIntensity(0.5f)
        assertEquals(0.5f, half.lookStrength)
        assertEquals(full.grain / 2, half.grain, 1e-4f)
        assertEquals(full.vignette / 2, half.vignette, 1e-4f)
        assertEquals(full.flareAmount / 2, half.flareAmount, 1e-4f)
        val off = full.withLookIntensity(0f)
        assertEquals(0f, off.grain, 1e-4f)
        assertEquals(0f, off.flareAmount, 1e-4f)
        // A tweak on top of the look survives the round trip.
        val tweaked = full.copy(grain = full.grain + 0.2f)
        val roundTrip = tweaked.withLookIntensity(0.3f).withLookIntensity(1f)
        assertEquals(tweaked.grain, roundTrip.grain, 1e-4f)
        // Settings the look does not touch are left alone.
        val withBlur = full.copy(backgroundBlur = 0.6f).withLookIntensity(0.2f)
        assertEquals(0.6f, withBlur.backgroundBlur)
    }

    @Test
    fun renderAppliesCropBeforeEffects() {
        val img = coords(64, 48)
        val s = EditSettings(vignette = 0.5f, geometry = Geometry().withAspect(AspectRatio.SQUARE, 64, 48))
        val out = GeometryOps.render(img, s, Analysis())
        assertEquals(48, out.width)
        assertEquals(48, out.height)
    }

    @Test
    fun croppedPreviewReusesCachedStages() {
        val img = coords(64, 48)
        val analysis = Analysis(faces = listOf(Box(0.4f, 0.4f, 0.6f, 0.6f)))
        val s = EditSettings(vignette = 0.5f, geometry = Geometry().withAspect(AspectRatio.SQUARE, 64, 48))
        val renderer = PhotoRenderer()
        val first = renderer.render(img, s, analysis)
        assertTrue(first.pixels contentEquals GeometryOps.render(img, s, analysis).pixels)
        val all = renderer.lastRunStages
        val changed = s.copy(vignette = 0.8f)
        val second = renderer.render(img, changed, analysis)
        assertTrue(renderer.lastRunStages < all, "Only the vignette and later stages run again")
        assertTrue(second.pixels contentEquals GeometryOps.render(img, changed, analysis).pixels)
        val uncropped = renderer.render(img, changed.copy(geometry = Geometry()), analysis)
        assertEquals(64, uncropped.width)
    }
}
