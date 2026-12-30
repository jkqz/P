package app.prismo.imagefx

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class SurveillanceFxTest {

    private val grey = rgb(120, 120, 120)
    private fun flat(w: Int, h: Int) = Image(w, h, IntArray(w * h) { grey })
    private val date = StampDate(2026, 3, 9, 7, 5)

    private fun changed(img: Image, r: PixelRect): Int {
        var n = 0
        for (y in r.top until r.bottom) for (x in r.left until r.right) if (img[x, y] != grey) n++
        return n
    }

    @Test
    fun boxSurroundsTheFaceAndLeavesItVisible() {
        val face = Box(0.4f, 0.3f, 0.6f, 0.6f)
        val out = SurveillanceFx.trackFaces(flat(800, 600), listOf(face), FaceTracking.RED)
        val box = SurveillanceFx.boxFor(face, 800, 600)
        for (x in box.left until box.right) assertNotEquals(grey, out[x, box.top])
        for (y in box.top until box.bottom) assertNotEquals(grey, out[box.left, y])
        assertEquals(0, changed(out, PixelRect(325, 185, 150, 170)), "something was drawn over the face")
        assertTrue(changed(out, PixelRect(box.left, box.bottom, box.width, 80)) > 100, "no label under the box")
        assertEquals(0, changed(out, PixelRect(0, 0, 200, 100)))
    }

    @Test
    fun offOrNoFacesChangesNothing() {
        val img = flat(200, 100)
        assertTrue(SurveillanceFx.trackFaces(img, listOf(Box(0f, 0f, 1f, 1f)), FaceTracking.OFF) === img)
        assertTrue(SurveillanceFx.trackFaces(img, emptyList(), FaceTracking.WHITE) === img)
    }

    @Test
    fun everyFaceGetsItsOwnSteadyId() {
        val ids = (0 until 60).map { SurveillanceFx.idFor(it, 5) }
        assertEquals(60, ids.toSet().size)
        assertTrue(ids.all { it.matches(Regex("ID [A-Z]-[1-9]\\d{3}")) }, "$ids")
        // Another photo, another ID.
        val other = SurveillanceFx.seedFor(date.copy(minute = 6))
        assertNotEquals(SurveillanceFx.idFor(0, SurveillanceFx.seedFor(date)), SurveillanceFx.idFor(0, other))
    }

    @Test
    fun labelsNeverCoverAnotherFace() {
        val faces = (0 until 40).map { i ->
            val x = 0.02f + (i % 10) * 0.097f
            val y = 0.1f + (i / 10) * 0.2f
            Box(x, y, x + 0.05f, y + 0.09f)
        }
        val out = SurveillanceFx.trackFaces(flat(1440, 1080), faces, FaceTracking.GREEN)
        for (f in faces) {
            val r = PixelRect((f.left * 1440).toInt() + 4, (f.top * 1080).toInt() + 4, 60, 85)
            assertEquals(0, changed(out, r), "a label covers the face at $f")
        }
    }

    @Test
    fun facesAtTheEdgeAndTinyOnesAreSafe() {
        val faces = listOf(Box(-0.1f, -0.1f, 0.2f, 0.2f), Box(0.9f, 0.9f, 1.2f, 1.1f), Box(0.5f, 0.5f, 0.5f, 0.5f), Box(0f, 0f, 1f, 1f))
        for ((w, h) in listOf(1 to 1, 7 to 300, 300 to 7, 200 to 200)) {
            SurveillanceFx.trackFaces(flat(w, h), faces, FaceTracking.WHITE)
            for (bottom in listOf(false, true)) SurveillanceFx.clock(flat(w, h), date, faces, bottom)
        }
    }

    @Test
    fun clockFitsEveryShapeAndLabelsStayClearOfIt() {
        for ((w, h) in listOf(1440 to 1080, 810 to 1440, 1440 to 600, 1080 to 1080, 4096 to 3072)) for (bottom in listOf(false, true)) {
            val area = SurveillanceFx.clockArea(w, h, date, emptyList(), bottom)
            assertTrue(area.left > 0 && area.top > 0 && area.right < w && area.bottom < h, "$w x $h: $area")
            // A face right beside the clock would put its label there.
            val y = area.bottom.toFloat() / h
            val face = if (bottom) Box(0.1f, 0.6f, 0.25f, area.top.toFloat() / h - 0.03f) else Box(0.1f, y + 0.03f, 0.25f, y + 0.25f)
            val out = SurveillanceFx.trackFaces(flat(w, h), listOf(face), FaceTracking.WHITE, avoid = listOf(area))
            assertEquals(0, changed(out, area), "$w x $h: a label covers the clock")
        }
    }

    @Test
    fun clockMovesAwayFromAFaceInItsCorner() {
        val face = Box(0.02f, 0.02f, 0.4f, 0.4f)
        val area = SurveillanceFx.clockArea(1440, 1080, date, listOf(face), inViewfinder = false)
        assertTrue(area.left > 720 && area.top < 540, "$area")
        val low = SurveillanceFx.clockArea(1440, 1080, date, listOf(Box(0f, 0.6f, 0.4f, 1f)), inViewfinder = true)
        assertTrue(low.left > 720 && low.top > 540, "$low")
    }

    @Test
    fun lookLoadsTheWholeSetAndSurvivesSaving() {
        val s = EditSettings().withLook(Look.SURVEILLANCE)
        assertEquals(FaceTracking.WHITE, s.faceTracking)
        assertEquals(DateStamp.SECURITY, s.dateStamp)
        assertTrue(s.scanlines > 0f)
        assertEquals(s, SettingsCodec.decode(SettingsCodec.encode(s)))
        assertEquals(FaceTracking.OFF, s.withLook(Look.NOIR).faceTracking)
        val out = Renderer.render(flat(400, 300), s, Analysis(listOf(Box(0.4f, 0.4f, 0.6f, 0.7f))))
        assertEquals(400, out.width)
    }
}
