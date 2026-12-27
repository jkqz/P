package app.prismo

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.prismo.imagefx.Analysis
import app.prismo.imagefx.EditSettings
import app.prismo.imagefx.FacePrivacy
import app.prismo.imagefx.MaskRefine
import app.prismo.imagefx.Renderer
import app.prismo.PhotoIO.toImage
import com.google.mlkit.vision.common.InputImage
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runs the real ML Kit face detection and person segmentation on real photos.
 * The photos are public test images that CI downloads into androidTest/assets
 * before the run (see .github/workflows/android.yml); without them these tests skip.
 */
@RunWith(AndroidJUnit4::class)
class DetectionDeviceTest {

    private val analyzer = PhotoAnalyzer()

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
        // The selfie model is made for close-ups and finds only part of this full-length group:
        // the first emulator run measured 13%. Guard against it getting worse.
        assertTrue("person mask covers only $coverage", coverage > 0.10f)
    }

    @Test
    fun segmentationAndRefinementWorkEndToEnd() = runBlocking {
        val bitmap = photo("messi5.jpg")
        val mask = analyzer.segment(InputImage.fromBitmap(bitmap, 0))
        val faces = analyzer.detectFaces(bitmap)
        log("messi5: ${faces.size} faces, mask ${mask?.let { "${it.width}x${it.height}" }}")
        assertTrue("no face found", faces.isNotEmpty())
        val image = bitmap.toImage()
        if (mask != null) {
            val refined = MaskRefine.refine(image, mask)
            assertEquals(image.width * image.height, refined.size)
            assertTrue(refined.all { it in 0f..1f })
        }
        val settings = EditSettings(facePrivacy = FacePrivacy.BLUR, backgroundBlur = 0.6f)
        val start = System.nanoTime()
        val out = Renderer.render(image, settings, Analysis(faces, mask))
        log("messi5: privacy + background blur rendered in ${(System.nanoTime() - start) / 1_000_000} ms")
        assertEquals(image.width, out.width)
    }

    companion object {
        const val TAG = "PrismoDetect"
    }
}
