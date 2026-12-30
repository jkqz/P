package app.prismo.imagefx

import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FaceCoversTest {
    private val black = rgb(0, 0, 0)
    private val modes = FacePrivacy.entries.filter { it.drawn }
    private val face = Box(0.4f, 0.3f, 0.6f, 0.65f)

    private fun flat(w: Int, h: Int, c: Int) = Image(w, h, IntArray(w * h) { c })

    private fun band(slope: Float) = EyeBand.through(0.45f, 0.45f - slope, 0.55f, 0.45f + slope, face, 400, 300)

    private fun render(img: Image, s: EditSettings, a: Analysis) = GeometryOps.render(img, s, a)

    /** Two standing people whose bodies touch: left half and right half of one block. */
    private val left = Box(0.3f, 0.2f, 0.4f, 0.35f)
    private val right = Box(0.6f, 0.2f, 0.7f, 0.35f)
    private val pair = Mask(200, 150, FloatArray(200 * 150) { i ->
        val x = i % 200
        val y = i / 200
        if (x in 50..149 && y in 25..140) 1f else 0f
    })

    @Test
    fun nothingOfTheFaceShowsThrough() {
        // The same cover has to come out whatever the face looks like.
        val rnd = Random(3)
        val noise = Image(400, 300, IntArray(400 * 300) { rgb(rnd.nextInt(256), rnd.nextInt(256), rnd.nextInt(256)) })
        val plain = flat(400, 300, rgb(200, 90, 60))
        for (mode in modes) for (slope in listOf(0f, 0.05f, -0.09f)) {
            val a = Analysis(listOf(face), eyes = listOf(band(slope)))
            val s = EditSettings(facePrivacy = mode)
            val one = render(noise, s, a)
            val two = render(plain, s, a)
            for (y in 90 until 195) for (x in 160 until 240) {
                val dx = (x - 200) / 40f
                val dy = (y - 142.5f) / 52.5f
                if (dx * dx + dy * dy < 1f) assertEquals(one[x, y], two[x, y], "$mode at $slope shows ($x, $y)")
            }
        }
    }

    @Test
    fun drawnAreasAreFullyReplaced() {
        val a = flat(300, 200, rgb(250, 0, 0))
        val b = flat(300, 200, rgb(0, 0, 250))
        for (mode in modes) for (area in listOf(Box(0.1f, 0.1f, 0.9f, 0.2f), Box(0.5f, 0.1f, 0.55f, 0.9f), Box(0.2f, 0.2f, 0.21f, 0.21f))) {
            val s = EditSettings(facePrivacy = mode, hiddenAreas = listOf(area))
            val one = render(a, s, Analysis())
            val two = render(b, s, Analysis())
            for (y in 0 until 200) for (x in 0 until 300) {
                val fx = (x + 0.5f) / 300
                val fy = (y + 0.5f) / 200
                if (fx > area.left && fx < area.right && fy > area.top && fy < area.bottom) {
                    assertEquals(one[x, y], two[x, y], "$mode shows ($x, $y) in $area")
                }
            }
        }
    }

    @Test
    fun silhouetteTakesTheChosenPersonOnly() {
        val img = flat(400, 300, rgb(180, 180, 180))
        val a = Analysis(listOf(left, right), pair)
        val s = EditSettings(facePrivacy = FacePrivacy.SILHOUETTE)
        val both = render(img, s, a)
        assertEquals(black, both[130, 240])
        assertEquals(black, both[270, 240])
        assertEquals(img[40, 240], both[40, 240])
        val one = render(img, s.copy(visibleFaces = setOf(1)), a)
        assertEquals(black, one[130, 240])
        assertEquals(img[270, 240], one[270, 240])
        assertEquals(img[260, 82], one[260, 82])
    }

    @Test
    fun silhouetteLeavesPeopleWithoutAFaceAlone() {
        val img = flat(400, 300, rgb(180, 180, 180))
        val apart = Mask(200, 150, FloatArray(200 * 150) { i -> if (i % 200 in 50..90 || i % 200 in 130..170) 1f else 0f })
        val out = render(img, EditSettings(facePrivacy = FacePrivacy.SILHOUETTE), Analysis(listOf(left), apart))
        assertEquals(black, out[140, 240])
        assertEquals(img[300, 240], out[300, 240])
    }

    @Test
    fun silhouetteCoversAHeadTheOutlineMissed() {
        val img = flat(400, 300, rgb(180, 180, 180))
        val s = EditSettings(facePrivacy = FacePrivacy.SILHOUETTE)
        for (mask in listOf(null, Mask(200, 150))) {
            val out = render(img, s, Analysis(listOf(face), mask))
            assertEquals(black, out[200, 142])
            assertEquals(black, out[200, 92])
            assertEquals(img[200, 280], out[200, 280])
        }
    }

    @Test
    fun aCorrectedOutlineRedrawsTheSilhouette() {
        val img = flat(400, 300, rgb(180, 180, 180))
        val cache = RenderCache()
        val s = EditSettings(facePrivacy = FacePrivacy.SILHOUETTE)
        val before = cache.render(img, s, Analysis(listOf(left), null))
        val after = cache.render(img, s, Analysis(listOf(left), pair))
        assertEquals(img[140, 240], before[140, 240])
        assertEquals(black, after[140, 240])
    }

    @Test
    fun theExportMatchesThePreview() {
        val a = Analysis(listOf(face), eyes = listOf(band(0.04f)))
        for (mode in modes) {
            val small = render(flat(400, 300, rgb(180, 180, 180)), EditSettings(facePrivacy = mode), a)
            val big = Ops.resize(render(flat(1600, 1200, rgb(180, 180, 180)), EditSettings(facePrivacy = mode), a), 400, 300)
            val diff = small.pixels.indices.sumOf { abs(green(small.pixels[it]) - green(big.pixels[it])).toLong() }
            // Averaged over the cover, which is about a tenth of the photo.
            assertTrue(diff / 12_000 < 30, "$mode differs by ${diff / 12_000}")
        }
    }
}
