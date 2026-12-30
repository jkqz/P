package app.prismo.imagefx

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class SmartEditTest {

    private fun photo(w: Int = 160, h: Int = 120, colour: (Float, Float) -> Int) =
        Image(w, h, IntArray(w * h) { i -> colour((i % w) / (w - 1f), (i / w) / (h - 1f)) })

    private fun grey(l: Float) = (l * 255).toInt().let { rgb(it, it, it) }

    private val ramp = photo { x, _ -> grey(x) }
    private val meadow = photo { x, y -> rgb((60 + 50 * x).toInt(), (90 + 70 * y).toInt(), 50) }
    private val sunset = photo { x, y -> rgb(255, (110 + 100 * y).toInt(), (30 + 60 * x).toInt()) }
    private val snow = photo { x, y -> if (x in 0.4f..0.5f && y > 0.5f) rgb(30, 40, 70) else rgb(215, 224, 236) }
    private val neonNight = photo { x, y ->
        if (y in 0.4f..0.6f && x > 0.3f) rgb(240, 30, 220) else rgb(8, 8, 16)
    }
    private val lampNight = photo { x, y -> if (y in 0.4f..0.46f) rgb(250, 210, 150) else rgb((14 + 10 * x).toInt(), 14, 18) }

    private fun best(photo: Image, analysis: Analysis = Analysis()) = SmartEdit.suggest(photo, analysis, EditSettings()).first()

    @Test
    fun picksAStyleThatFitsThePhoto() {
        assertEquals(Look.NOIR, best(ramp).settings.look)
        assertEquals(Look.INFRARED, best(meadow).settings.look)
        assertEquals(Look.GOLDEN_HOUR, best(sunset).settings.look)
        assertEquals(Look.ARCTIC, best(snow).settings.look)
        assertEquals(Look.CYBERPUNK, best(neonNight).settings.look)
        assertEquals(Look.RAIN_CITY, best(lampNight).settings.look)
    }

    @Test
    fun neverTurnsPeopleInfrared() {
        val face = Analysis(faces = listOf(Box(0.4f, 0.3f, 0.6f, 0.6f)))
        assertTrue(SmartEdit.suggest(meadow, face, EditSettings()).none { it.settings.look == Look.INFRARED })
    }

    @Test
    fun isRepeatableAndOffersDifferentStyles() {
        val once = SmartEdit.suggest(sunset, Analysis(), EditSettings())
        assertEquals(once, SmartEdit.suggest(sunset, Analysis(), EditSettings()))
        assertEquals(4, once.map { it.name }.toSet().size)
        assertEquals(once.sortedByDescending { it.score }, once)
        // What was on before makes no difference to the pick.
        val busy = EditSettings(exposure = 1f, glitch = 1f, backgroundBlur = 1f, flareX = 0.1f, flareY = 0.1f).withLook(Look.MATRIX)
        assertEquals(once, SmartEdit.suggest(sunset, Analysis(), busy))
    }

    @Test
    fun correctsLightButLeavesNightDark() {
        val dim = photo { x, y -> rgb((30 + 50 * x).toInt(), (45 + 50 * y).toInt(), 60) }
        assertTrue(SmartEdit.correct(EditSettings(), PhotoStats.measure(dim)).exposure > 0.1f)
        val bright = photo { x, y -> rgb((190 + 40 * x).toInt(), (170 + 40 * y).toInt(), 150) }
        assertTrue(SmartEdit.correct(EditSettings(), PhotoStats.measure(bright)).exposure < 0f)
        val night = Adjust.apply(lampNight, SmartEdit.correct(EditSettings(), PhotoStats.measure(lampNight)))
        assertTrue(PhotoStats.measure(night).middle < 0.25f)
    }

    @Test
    fun removesAColourCast() {
        val yellowed = photo { x, _ -> val l = 0.25f + 0.5f * x; rgb((l * 255).toInt(), (l * 245).toInt(), (l * 218).toInt()) }
        val before = PhotoStats.measure(yellowed)
        val after = PhotoStats.measure(Adjust.apply(yellowed, SmartEdit.correct(EditSettings(), before)))
        assertTrue(after.castWarm < before.castWarm * 0.8f, "${before.castWarm} to ${after.castWarm}")
    }

    @Test
    fun keepsWhatBelongsToThePhoto() {
        val mine = EditSettings(
            facePrivacy = FacePrivacy.PIXELATE, faceStrength = 0.9f, visibleFaces = setOf(1),
            hiddenAreas = listOf(Box(0f, 0f, 0.2f, 0.2f)), geometry = Geometry(crop = Box(0.1f, 0.1f, 0.9f, 0.8f)),
            texts = listOf(TextLayer("hi")), stampDate = StampDate(2026, 12, 30, 9, 5),
        )
        for (s in SmartEdit.suggest(sunset, Analysis(), mine).map { it.settings }) {
            assertEquals(mine.facePrivacy, s.facePrivacy)
            assertEquals(mine.faceStrength, s.faceStrength)
            assertEquals(mine.visibleFaces, s.visibleFaces)
            assertEquals(mine.hiddenAreas, s.hiddenAreas)
            assertEquals(mine.geometry, s.geometry)
            assertEquals(mine.texts, s.texts)
            assertEquals(mine.stampDate, s.stampDate)
        }
    }

    @Test
    fun judgesOnlyWhatTheCropShows() {
        val half = photo { x, _ -> if (x < 0.5f) rgb(60, 180, 40) else grey(x) }
        val cropped = EditSettings(geometry = Geometry(crop = Box(0.55f, 0f, 1f, 1f)))
        assertEquals(Look.NOIR, SmartEdit.suggest(half, Analysis(), cropped).first().settings.look)
        assertNotEquals(Look.NOIR, best(half).settings.look)
    }

    @Test
    fun cinemaBarsNeverCutOffAHead() {
        val wide = photo(w = 192, h = 108) { x, y -> rgb((90 + 80 * x).toInt(), (80 + 60 * y).toInt(), 120) }
        fun cinematic(a: Analysis) = SmartEdit.suggest(wide, a, EditSettings(), count = 99).first { it.settings.look == Look.CINEMATIC }
        assertTrue(cinematic(Analysis()).settings.letterbox)
        assertFalse(cinematic(Analysis(faces = listOf(Box(0.4f, 0.02f, 0.5f, 0.2f)))).settings.letterbox)
    }

    @Test
    fun everyLookTakesPart() {
        val offered = SmartEdit.suggest(ramp, Analysis(), EditSettings(), count = 99).map { it.settings.look }
        assertEquals(Look.entries.toSet(), offered.toSet())
    }

    @Test
    fun copesWithTinyAndFlatPhotos() {
        for (l in listOf(0f, 0.5f, 1f)) for ((w, h) in listOf(1 to 1, 40 to 3, 64 to 64)) {
            val all = SmartEdit.suggest(photo(w, h) { _, _ -> grey(l) }, Analysis(), EditSettings(), count = 99)
            assertTrue(all.all { it.score.isFinite() && it.settings.exposure in -1f..1f })
        }
    }
}
