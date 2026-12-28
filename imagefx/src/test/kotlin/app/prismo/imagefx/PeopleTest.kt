package app.prismo.imagefx

import kotlin.math.abs
import kotlin.math.ln
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PeopleTest {

    private fun near(expected: Float, actual: Float, tolerance: Float = 0.01f) =
        assertTrue(abs(expected - actual) <= tolerance, "expected $expected, got $actual")

    @Test
    fun anchorsMatchTheModel() {
        val a = PersonDetection.anchors(448)
        assertEquals(37629, a.size / 4) // the model's output size
        // cy, cx, h, w of a square, a wide and a tall box.
        listOf(4f, 4f, 24f, 24f, 4f, 4f, 16.97f, 33.94f, 4f, 4f, 33.94f, 16.97f).forEachIndexed { i, v -> near(v, a[i]) }
        near(12f, a[9 * 4 + 1])
    }

    @Test
    fun decodesBoxesAndDropsDuplicates() {
        val anchors = floatArrayOf(100f, 100f, 40f, 40f, 102f, 100f, 40f, 40f, 300f, 200f, 40f, 40f, 50f, 300f, 40f, 40f)
        val scores = floatArrayOf(0.6f, 0.9f, 0.5f, 0.1f)
        val offsets = FloatArray(16)
        offsets[2 * 4] = 0.5f // down by half an anchor
        offsets[2 * 4 + 2] = ln(2f) // twice as tall
        val people = PersonDetection.decode(scores, 1, offsets, anchors, usedWidth = 400f, usedHeight = 400f)
        assertEquals(listOf(0.9f, 0.5f), people.map { it.score })
        near(82f / 400, people[0].box.top)
        near(280f / 400, people[1].box.top)
        near(360f / 400, people[1].box.bottom)
        near(180f / 400, people[1].box.left)
    }

    @Test
    fun cropsStayInsideThePhotoAndHoldThePerson() {
        for (box in listOf(Box(0f, 0.1f, 0.2f, 1f), Box(0.7f, 0f, 1f, 0.3f), Box(0f, 0f, 1f, 1f), Box(0.5f, 0.5f, 0.501f, 0.501f))) {
            val c = PeopleMask.cropFor(box, 1440, 1080)
            assertTrue(c.left >= 0 && c.top >= 0 && c.width > 0 && c.height > 0)
            assertTrue(c.right <= 1440 && c.bottom <= 1080, "$c")
            assertTrue(c.left <= box.left * 1440 + 1 && c.right >= box.right * 1440 - 1, "$box in $c")
            assertTrue(c.top <= box.top * 1080 + 1 && c.bottom >= box.bottom * 1080 - 1, "$box in $c")
        }
    }

    @Test
    fun masksOfSeveralPeopleLandWhereTheyStand() {
        val left = Box(0.1f, 0.2f, 0.3f, 0.8f)
        val right = Box(0.7f, 0.2f, 0.9f, 0.8f)
        val people = PeopleMask(1000, 500)
        for (p in listOf(left, right)) {
            // A model that calls everything it sees a person.
            people.add(p, PeopleMask.cropFor(p, 1000, 500), Mask(8, 8, FloatArray(64) { 1f }))
        }
        val m = people.build()
        fun at(x: Float, y: Float) = m.values[(y * m.height).toInt() * m.width + (x * m.width).toInt()]
        near(1f, at(0.2f, 0.5f))
        near(1f, at(0.8f, 0.5f))
        near(0f, at(0.5f, 0.5f)) // between them
        near(0f, at(0.2f, 0.02f)) // above their heads
    }

    @Test
    fun softRampOutsideThePersonIsCutAway() {
        // A flat grey photo, so only the ramp decides. The model's outline (0.5) is at x = 200.
        val img = Image(400, 100, IntArray(40000) { rgb(128, 128, 128) })
        val mask = Mask(400, 100, FloatArray(40000) { i -> clamp01(0.5f - (i % 400 - 200) / 40f) })
        val m = MaskRefine.refine(img, mask)
        val row = 50 * 400
        assertTrue(m[row + 206] == 0f, "background past the outline is still ${m[row + 206]} person")
        assertTrue(m[row + 188] == 1f, "the person lost ${1 - m[row + 188]} inside the outline")
    }

    @Test
    fun faceComesFromTheLargestSkinPatchOnThePerson() {
        val person = Box(0.5f, 0f, 1f, 1f)
        val crop = PixelRect(400, 0, 600, 600)
        // On a 60 x 60 mask: a big patch on a neighbour, a face on the person, and a speck.
        val skin = Mask(60, 60, FloatArray(3600) { i ->
            val x = i % 60
            val y = i / 60
            if ((x < 8 && y < 40) || (x in 30..39 && y in 10..21) || (x == 50 && y == 50)) 0.9f else 0.1f
        })
        val face = FaceBoxes.fromSkin(person, crop, skin, 1000, 600)!!
        near(0.7f, face.left)
        near(0.8f, face.right)
        near(100f / 600, face.top)
        near(220f / 600, face.bottom)
        assertEquals(null, FaceBoxes.fromSkin(person, crop, Mask(60, 60), 1000, 600))
    }

    @Test
    fun newFacesAreAddedAfterTheKnownOnes() {
        val known = listOf(Box(0.6f, 0.1f, 0.7f, 0.2f), Box(0.1f, 0.1f, 0.2f, 0.2f))
        val fresh = Box(0.4f, 0.4f, 0.5f, 0.5f)
        val all = FaceBoxes.addNew(known, listOf(Box(0.09f, 0.09f, 0.21f, 0.21f), fresh, fresh))
        assertEquals(known + fresh, all)
    }
}
