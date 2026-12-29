package app.prismo

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.provider.MediaStore
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.prismo.imagefx.Analysis
import app.prismo.imagefx.Box
import app.prismo.imagefx.EditSettings
import app.prismo.imagefx.FacePrivacy
import app.prismo.imagefx.MaskRefine
import app.prismo.imagefx.Renderer
import app.prismo.PhotoIO.toBitmap
import app.prismo.PhotoIO.toImage
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * Runs the real face detection and person cutout on real photos.
 * The photos are public test images that CI downloads into androidTest/assets
 * before the run (see .github/workflows/android.yml); without them these tests skip.
 */
@RunWith(AndroidJUnit4::class)
class DetectionDeviceTest {

    private val analyzer = PhotoAnalyzer(InstrumentationRegistry.getInstrumentation().targetContext)

    @After
    fun tearDown() = analyzer.close()

    private fun photo(name: String): Bitmap {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val exists = runCatching { assets.open(name).close() }.isSuccess
        assumeTrue("test photo $name not downloaded", exists)
        val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
        return assets.open(name).use { BitmapFactory.decodeStream(it, null, options)!! }
    }

    private fun log(msg: String) {
        Log.i(TAG, msg)
        println("$TAG: $msg")
    }

    @Test
    fun findsMostFacesInAClassPhoto() = runBlocking {
        // 57 people, faces about 2% of the frame wide.
        val bitmap = photo("class57.png")
        val single = analyzer.detectFaces(bitmap, tiled = false)
        val tiled = analyzer.detectFaces(bitmap, tiled = true)
        log("class57: ${single.size} faces in one pass, ${tiled.size} with tiles")
        assertTrue("tiling lost faces: ${single.size} -> ${tiled.size}", tiled.size >= single.size)
        assertTrue("only ${tiled.size} of 57 faces found", tiled.size >= 25)
        // No face should be reported twice.
        for (i in tiled.indices) for (j in i + 1 until tiled.size) {
            val a = tiled[i]
            val b = tiled[j]
            val overlaps = a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom &&
                (kotlin.math.abs(a.centerX - b.centerX) < a.width / 2 && kotlin.math.abs(a.centerY - b.centerY) < a.height / 2)
            assertTrue("duplicate face at (${a.centerX}, ${a.centerY})", !overlaps)
        }
    }

    @Test
    fun findsEveryoneInAFamilyPortrait() = runBlocking {
        val bitmap = photo("addams-family.png")
        val analysis = analyzer.analyze(bitmap)
        log("addams-family: ${analysis.faces.size} faces, mask ${analysis.personMask?.let { "${it.width}x${it.height}" }}")
        // Seven people stand or sit in frame.
        assertTrue("only ${analysis.faces.size} faces", analysis.faces.size >= 5)
        val mask = analysis.personMask
        assertNotNull("no person found", mask)
        val coverage = mask!!.values.count { it > 0.5f }.toFloat() / mask.values.size
        log("addams-family: person mask covers ${(coverage * 100).toInt()}%")
        // The whole-photo model used before found only 13% here.
        assertTrue("person mask covers only $coverage", coverage > 0.20f)
    }

    @Test
    fun segmentationAndRefinementWorkEndToEnd() = runBlocking {
        val bitmap = photo("messi5.jpg")
        val analysis = analyzer.analyze(bitmap)
        val (faces, mask) = analysis
        log("messi5: ${faces.size} faces, mask ${mask?.let { "${it.width}x${it.height}" }}")
        assertTrue("no face found", faces.isNotEmpty())
        assertNotNull("no person found", mask)
        val image = bitmap.toImage()
        val refined = MaskRefine.refine(image, mask!!)
        assertEquals(image.width * image.height, refined.size)
        assertTrue(refined.all { it in 0f..1f })
        val settings = EditSettings(facePrivacy = FacePrivacy.BLUR, backgroundBlur = 0.6f)
        val start = System.nanoTime()
        val out = Renderer.render(image, settings, Analysis(faces, mask))
        log("messi5: privacy + background blur rendered in ${(System.nanoTime() - start) / 1_000_000} ms")
        assertEquals(image.width, out.width)
    }

    /** The eyes of Lena and Messi, marked by hand, have to lie under the band drawn over them. */
    @Test
    fun coversTheEyes() = runBlocking {
        val marked = mapOf(
            "messi5.jpg" to listOf(MESSI_EYES),
            "lena.jpg" to listOf(LENA_EYES),
        )
        for ((name, people) in marked) {
            val bitmap = photo(name)
            val analysis = analyzer.analyze(bitmap)
            assertEquals(analysis.faces.size, analysis.eyes.size)
            log("$name: faces ${analysis.faces}, eyes ${analysis.eyes}")
            for (eyes in people) for ((x, y) in eyes) {
                val covered = analysis.eyes.any { band ->
                    val p = band.pixels(bitmap.width, bitmap.height)
                    val dx = x - p.cx
                    val dy = y - p.cy
                    abs(dx * p.ux + dy * p.uy) < p.halfLength * 0.9f && abs(dy * p.ux - dx * p.uy) < p.halfHeight * 0.75f
                }
                assertTrue("$name: eye at ($x, $y) is not covered", covered)
            }
        }
        // Every sample photo with its bars, to look at.
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val names = listOf("lena.jpg", "messi5.jpg", "addams-family.png") +
            assets.list("people")!!.filter { it.endsWith(".jpg") }.map { "people/$it" }
        for (name in names) {
            val bitmap = photo(name)
            val analysis = analyzer.analyze(bitmap)
            // Compact enough to redraw the covers from the log: face box, then the band's three points.
            for ((face, e) in analysis.faces.zip(analysis.eyes)) {
                val points = listOf(face.left, face.top, face.right, face.bottom, e.centerX, e.centerY, e.endX, e.endY, e.edgeX, e.edgeY)
                log("band ${name.substringAfter('/')} ${points.joinToString(" ") { "%.4f".format(it) }}")
            }
            for (mode in listOf(FacePrivacy.EYE_BAR, FacePrivacy.EYE_BLUR)) {
                val out = Renderer.render(bitmap.toImage(), EditSettings(facePrivacy = mode), analysis).toBitmap()
                save(out, "eyes-${name.substringAfter('/').substringBefore('.')}-${mode.name}")
            }
        }
    }

    private fun save(bitmap: Bitmap, name: String) {
        val resolver = InstrumentationRegistry.getInstrumentation().targetContext.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "$name.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/PrismoTest")
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)!!
        resolver.openOutputStream(uri)!!.use { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }
    }

    /**
     * Photos from the COCO validation set with outlines and faces marked by hand
     * (annotations CC BY 4.0, cocodataset.org). Each line of faces.txt is a photo id
     * and the nose of every face that shows both eyes.
     */
    @Test
    fun outlinesAndFacesMatchHandMarkedPhotos() = runBlocking {
        val lines = InstrumentationRegistry.getInstrumentation().context.assets
            .open("people/faces.txt").bufferedReader().use { it.readLines() }.filter { it.isNotBlank() }
        var overlap = 0.0
        var spill = 0.0
        var missing = 0.0
        var marked = 0
        var mlKitFound = 0
        var found = 0
        var offPerson = 0
        var ms = 0L
        for (line in lines) {
            val id = line.substringBefore(' ')
            val noses = line.split(' ').drop(1).map { p -> p.split(',').let { it[0].toFloat() to it[1].toFloat() } }
            val bitmap = photo("people/$id.jpg")
            val truth = photo("people/$id.png").toImage()
            val image = bitmap.toImage()
            fun isPerson(i: Int) = (truth.pixels[i] and 0xFF) > 127

            val quick = analyzer.detectFaces(bitmap)
            val start = System.nanoTime()
            val analysis = analyzer.analyze(bitmap)
            ms += (System.nanoTime() - start) / 1_000_000
            fun hits(faces: List<Box>) =
                noses.count { (x, y) -> faces.any { x in it.left..it.right && y in it.top..it.bottom } }
            marked += noses.size
            mlKitFound += hits(quick)
            found += hits(analysis.faces)
            offPerson += analysis.faces.count {
                val x = (it.centerX * image.width).toInt().coerceIn(0, image.width - 1)
                val y = (it.centerY * image.height).toInt().coerceIn(0, image.height - 1)
                !isPerson(y * image.width + x)
            }

            val mask = analysis.personMask?.let { MaskRefine.refine(image, it) } ?: FloatArray(image.pixels.size)
            var both = 0
            var either = 0
            var outside = 0.0
            var inside = 0.0
            var person = 0
            for (i in mask.indices) {
                val t = isPerson(i)
                val m = mask[i] > 0.5f
                if (t && m) both++
                if (t || m) either++
                if (t) { person++; inside += 1 - mask[i] } else outside += mask[i]
            }
            val iou = both.toDouble() / either.coerceAtLeast(1)
            overlap += iou / lines.size
            spill += outside / person.coerceAtLeast(1) / lines.size
            missing += inside / person.coerceAtLeast(1) / lines.size
            log("people/$id: overlap ${"%.2f".format(iou)}, faces ${hits(analysis.faces)}/${noses.size}, ${analysis.faces.size} boxes")
        }
        log(
            "people: overlap %.3f, spill %.3f, missing %.3f; faces %d of %d (%d with ML Kit alone), %d off a person; %d ms each"
                .format(overlap, spill, missing, found, marked, mlKitFound, offPerson, ms / lines.size),
        )
        assertTrue("overlap with the true outline is only $overlap", overlap > 0.70)
        assertTrue("looking at skin added no faces", found > mlKitFound)
        assertTrue("found only $found of $marked faces", found >= marked * 0.85)
    }

    companion object {
        const val TAG = "PrismoDetect"

        /** Pupils in pixels, marked by hand. */
        val MESSI_EYES = listOf(239f to 108f, 252f to 106f)
        val LENA_EYES = listOf(265f to 266f, 329f to 267f)
    }
}
