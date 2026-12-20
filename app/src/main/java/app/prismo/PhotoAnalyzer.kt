package app.prismo

import android.graphics.Bitmap
import app.prismo.imagefx.Analysis
import app.prismo.imagefx.Box
import app.prismo.imagefx.FaceBoxes
import app.prismo.imagefx.Mask
import app.prismo.imagefx.PixelRect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.tasks.await
import java.nio.ByteOrder
import kotlin.math.max

/**
 * Finds faces and the person in a photo, fully on-device with ML Kit.
 * Results are normalized so they apply to the preview and to the full-size export alike.
 */
class PhotoAnalyzer {

    private val faceDetector = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .setMinFaceSize(MIN_FACE_SIZE)
            .build(),
    )

    private val segmenter = Segmentation.getClient(
        SelfieSegmenterOptions.Builder()
            .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
            .build(),
    )

    suspend fun analyze(bitmap: Bitmap): Analysis = coroutineScope {
        val faces = async { runCatching { detectFaces(bitmap) }.getOrDefault(emptyList()) }
        val mask = async { runCatching { segment(InputImage.fromBitmap(bitmap, 0)) }.getOrNull() }
        Analysis(faces = faces.await(), personMask = mask.await())
    }

    /**
     * One pass over the whole photo, then one per overlapping tile, so faces in
     * group shots (a few percent of the frame wide) get enough pixels to be found.
     */
    suspend fun detectFaces(bitmap: Bitmap, tiled: Boolean = true): List<Box> = coroutineScope {
        val w = bitmap.width
        val h = bitmap.height
        val found = ArrayList<Box>()
        found += faceDetector.process(InputImage.fromBitmap(bitmap, 0)).await().map { face ->
            val r = face.boundingBox
            Box.fromPixels(r.left.toFloat(), r.top.toFloat(), r.right.toFloat(), r.bottom.toFloat(), w, h)
        }
        if (tiled && max(w, h) >= MIN_TILED_EDGE) {
            for (tile in FaceBoxes.tiles(w, h)) {
                ensureActive()
                val crop = Bitmap.createBitmap(bitmap, tile.left, tile.top, tile.width, tile.height)
                val boxes = try {
                    faceDetector.process(InputImage.fromBitmap(crop, 0)).await().map { face ->
                        val r = face.boundingBox
                        PixelRect(r.left, r.top, r.width(), r.height())
                    }
                } finally {
                    if (crop !== bitmap) crop.recycle()
                }
                found += FaceBoxes.fromTile(tile, boxes, w, h)
            }
        }
        // Boxes can poke out of the frame for faces at the edge.
        FaceBoxes.merge(found).map {
            Box(it.left.coerceIn(0f, 1f), it.top.coerceIn(0f, 1f), it.right.coerceIn(0f, 1f), it.bottom.coerceIn(0f, 1f))
        }.filter { it.width > 0f && it.height > 0f }
    }

    suspend fun segment(input: InputImage): Mask? {
        val result = segmenter.process(input).await()
        val buffer = result.buffer.order(ByteOrder.nativeOrder())
        buffer.rewind()
        val values = FloatArray(result.width * result.height)
        buffer.asFloatBuffer().get(values)
        // A mask with almost no person in it is more likely noise than a subject.
        val coverage = values.count { it > 0.5f }.toFloat() / values.size
        return if (coverage < 0.01f) null else Mask(result.width, result.height, values)
    }

    fun close() {
        faceDetector.close()
        segmenter.close()
    }

    companion object {
        /** Smallest face to look for, as a fraction of the image (or tile) width. */
        const val MIN_FACE_SIZE = 0.03f

        /** Below this size tiles would be too small to add anything. */
        const val MIN_TILED_EDGE = 800
    }
}
