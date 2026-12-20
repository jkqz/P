package app.prismo

import android.graphics.Bitmap
import app.prismo.imagefx.Analysis
import app.prismo.imagefx.Box
import app.prismo.imagefx.Mask
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.tasks.await
import java.nio.ByteOrder

/**
 * Finds faces and the person in a photo, fully on-device with ML Kit.
 * Results are normalized so they apply to the preview and to the full-size export alike.
 */
class PhotoAnalyzer {

    private val faceDetector = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .setMinFaceSize(0.04f)
            .build(),
    )

    private val segmenter = Segmentation.getClient(
        SelfieSegmenterOptions.Builder()
            .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
            .build(),
    )

    suspend fun analyze(bitmap: Bitmap): Analysis = coroutineScope {
        val input = InputImage.fromBitmap(bitmap, 0)
        val faces = async { runCatching { detectFaces(input, bitmap.width, bitmap.height) }.getOrDefault(emptyList()) }
        val mask = async { runCatching { segment(input) }.getOrNull() }
        Analysis(faces = faces.await(), personMask = mask.await())
    }

    private suspend fun detectFaces(input: InputImage, width: Int, height: Int): List<Box> =
        faceDetector.process(input).await().map { face ->
            val r = face.boundingBox
            Box.fromPixels(r.left.toFloat(), r.top.toFloat(), r.right.toFloat(), r.bottom.toFloat(), width, height)
        }

    private suspend fun segment(input: InputImage): Mask? {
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
}
