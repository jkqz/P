package app.prismo.imagefx

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Checks the camera-like background blurs and the covers for the eyes. */
class BlurTest {

    private fun flat(w: Int, h: Int, c: Int) = Image(w, h, IntArray(w * h) { c })

    private fun noise(w: Int, h: Int): Image {
        val rnd = Random(3)
        return Image(w, h, IntArray(w * h) { rgb(rnd.nextInt(256), rnd.nextInt(256), rnd.nextInt(256)) })
    }

    private fun near(a: Int, b: Int, tolerance: Int) =
        abs(red(a) - red(b)) <= tolerance && abs(green(a) - green(b)) <= tolerance && abs(blue(a) - blue(b)) <= tolerance

    private fun blurs(img: Image, weight: FloatArray? = null) = mapOf(
        "small disc" to LensFx.disc(img, 3.3f, weight),
        "disc" to LensFx.disc(img, 30f, weight),
        "motion" to LensFx.motion(img, 25f, 0.2f, weight),
        "long motion" to LensFx.motion(img, 90f, 0.7f, weight),
        "zoom" to LensFx.zoom(img, 0.2f, 0.4f, 0.6f, weight),
    )

    @Test
    fun flatColoursStayTheSame() {
        for (c in listOf(rgb(3, 60, 200), rgb(255, 255, 255), rgb(0, 0, 0), rgb(230, 128, 17))) {
            for ((name, out) in blurs(flat(201, 143, c))) {
                assertTrue(out.pixels.all { near(it, c, 1) }, "$name changed a flat colour")
                assertEquals(201 to 143, out.width to out.height)
            }
        }
        val soft = Ops.blur(flat(80, 60, rgb(101, 57, 33)), 20f)
        assertTrue(soft.pixels.all { near(it, rgb(101, 57, 33), 3) }, "blur darkened a flat colour")
    }

    @Test
    fun aLightOpensIntoAnEvenRoundDisc() {
        val img = flat(161, 161, rgb(10, 10, 10))
        for (y in 79..81) for (x in 79..81) img.pixels[y * 161 + x] = rgb(255, 255, 255)
        val out = LensFx.disc(img, 12f)
        val centre = red(out[80, 80])
        assertTrue(centre > 25, "the light vanished: $centre")
        for (k in 0 until 16) {
            val a = k * 2 * PI / 16
            fun at(r: Double) = red(out[(80 + r * cos(a)).toInt(), (80 + r * sin(a)).toInt()])
            assertTrue(abs(at(8.0) - centre) < 6, "uneven at $k: ${at(8.0)} vs $centre")
            assertTrue(at(17.0) < 13, "not round at $k: ${at(17.0)}")
        }
    }

    @Test
    fun pixelsWithoutWeightNeverShow() {
        // The left half is a red person; nothing of it may turn up in the blue background.
        val img = Image(200, 120, IntArray(200 * 120) { i -> if (i % 200 < 90) rgb(255, 0, 0) else rgb(0, 40, 200) })
        val weight = FloatArray(200 * 120) { i -> if (i % 200 < 90) 0f else 1f }
        for ((name, out) in blurs(img, weight)) {
            for (y in 0 until 120) for (x in 100 until 200) assertTrue(near(out[x, y], rgb(0, 40, 200), 1), "$name bled at $x,$y")
        }
    }

    // ---- Eyes ----

    private val face = Box(0.3f, 0.2f, 0.7f, 0.8f)

    /** Pupils of a 160 px wide face around (200, 140), tilted by [degrees]. */
    private fun tilted(degrees: Int): EyeBand {
        val a = degrees * PI.toFloat() / 180f
        val dx = 30f * cos(a)
        val dy = 30f * sin(a)
        return EyeBand.through((200 - dx) / 400, (140 - dy) / 300, (200 + dx) / 400, (140 + dy) / 300, face, 400, 300)
    }

    private val eyeModes = listOf(FacePrivacy.EYE_BAR, FacePrivacy.EYE_BLUR)

    @Test
    fun eyeCoversHideOnlyTheEyes() {
        val img = noise(400, 300)
        for (degrees in listOf(0, 25, -40, 90)) for (mode in eyeModes) {
            val s = EditSettings(facePrivacy = mode)
            val out = GeometryOps.render(img, s, Analysis(faces = listOf(face), eyes = listOf(tilted(degrees))))
            val a = degrees * PI / 180
            for (side in listOf(-1, 1)) {
                val x = (200 + side * 30 * cos(a)).toInt()
                val y = (140 + side * 30 * sin(a)).toInt()
                val hidden = (-3..3).sumOf { dy -> (-3..3).count { dx -> !near(img[x + dx, y + dy], out[x + dx, y + dy], 8) } }
                assertTrue(hidden > 40, "$mode at $degrees° left the eye at $x, $y readable")
                if (mode == FacePrivacy.EYE_BAR) assertEquals(rgb(0, 0, 0), out[x, y])
            }
            // The mouth, straight below the eyes along the face, stays.
            val mx = (200 - 62 * sin(a)).toInt()
            val my = (140 + 62 * cos(a)).toInt()
            assertEquals(img[mx, my], out[mx, my], "$mode at $degrees° reached the mouth")
        }
    }

    @Test
    fun eyeSizeGrowsTheCover() {
        val img = flat(400, 300, rgb(200, 200, 200))
        fun covered(size: Float) = GeometryOps.render(
            img, EditSettings(facePrivacy = FacePrivacy.EYE_BAR, eyeSize = size), Analysis(listOf(face), eyes = listOf(tilted(10))),
        ).pixels.count { red(it) < 100 }
        assertTrue(covered(0f) < covered(0.5f) && covered(0.5f) < covered(1f))
    }

    @Test
    fun eyeCoversFollowTheCropAndTheChosenFaces() {
        val img = flat(400, 300, rgb(200, 200, 200))
        val other = Box(0f, 0f, 0.1f, 0.15f)
        val analysis = Analysis(listOf(face, other), eyes = listOf(tilted(20), EyeBand.estimate(other)))
        val s = EditSettings(facePrivacy = FacePrivacy.EYE_BAR)
        // Covering first and turning after has to give the same as turning first.
        val g = Geometry(quarterTurns = 1, flipH = true, crop = Box(0.1f, 0.2f, 0.9f, 0.8f))
        val turned = GeometryOps.render(img, s.copy(geometry = g), analysis)
        val expected = GeometryOps.apply(GeometryOps.render(img, s, analysis), g)
        val off = turned.pixels.indices.count { !near(turned.pixels[it], expected.pixels[it], 90) }
        assertTrue(off < 20, "$off pixels differ")

        val shown = GeometryOps.render(img, s.copy(visibleFaces = setOf(0)), analysis)
        assertEquals(img[200, 140], shown[200, 140])
        assertEquals(rgb(0, 0, 0), shown[20, 18])
    }

    @Test
    fun oddFacesStillGetACover() {
        val img = flat(400, 300, rgb(200, 200, 200))
        val bands = listOf(
            EyeBand.estimate(face),
            EyeBand.at(0.65f, 0.45f, face),
            EyeBand.through(0.5f, 0.45f, 0.5f, 0.45f, face, 400, 300),
            // Half outside the photo.
            EyeBand.estimate(Box(0.9f, 0.3f, 1f, 0.5f)),
        )
        for (band in bands) for (mode in eyeModes) {
            val out = GeometryOps.render(img, EditSettings(facePrivacy = mode), Analysis(listOf(face), eyes = listOf(band)))
            val black = out.pixels.count { it == rgb(0, 0, 0) }
            if (mode == FacePrivacy.EYE_BAR) assertTrue(black > 300, "only $black pixels covered by $band")
        }
    }
}
