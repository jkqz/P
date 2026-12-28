package app.prismo

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import app.prismo.imagefx.Analysis
import app.prismo.imagefx.Box
import app.prismo.imagefx.FaceBoxes
import app.prismo.imagefx.Mask
import app.prismo.imagefx.PeopleMask
import app.prismo.imagefx.PixelRect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Finds faces and people in a photo, fully on-device: ML Kit looks for the faces,
 * [PersonModels] for the people and their outlines.
 * Results are normalized so they apply to the preview and to the full-size export alike.
 */
class PhotoAnalyzer(context: Context) {

    private val faceDetector = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .setMinFaceSize(MIN_FACE_SIZE)
            .build(),
    )

    private val models = PersonModels(context.applicationContext)

    suspend fun analyze(bitmap: Bitmap): Analysis = coroutineScope {
        val quickFaces = async { orElse(emptyList()) { detectFaces(bitmap) } }
        val people = orElse(emptyList()) { findPeople(bitmap) }
        val first = quickFaces.await()
        val faces = orElse(first) { addMissedFaces(bitmap, people, first) }
        val mask = orElse(null) { outlinePeople(bitmap, people, faces) }
        Analysis(faces = faces, personMask = mask)
    }

    /** The [block]'s result, or [fallback] if it fails; a cancelled job still stops. */
    private inline fun <T> orElse(fallback: T, block: () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w("PhotoAnalyzer", "A detection step failed", e)
        fallback
    }

    suspend fun findPeople(bitmap: Bitmap): List<Box> =
        withContext(Dispatchers.Default) { models.findPeople(bitmap).map { it.box } }

    /**
     * Looks again, enlarged, at the head of every person who has no face yet. This is for
     * faces that the passes over the photo miss because they are small, turned or half hidden.
     */
    suspend fun addMissedFaces(bitmap: Bitmap, people: List<Box>, known: List<Box>): List<Box> {
        val found = ArrayList<Box>()
        for (person in people.filter { p -> known.none { holds(p, it) } }.take(MAX_PEOPLE)) {
            currentCoroutineContext().ensureActive()
            val crop = PeopleMask.headCrop(person, bitmap.width, bitmap.height)
            if (max(crop.width, crop.height) < MIN_HEAD_CROP) continue
            val scale = max(1f, HEAD_EDGE / max(crop.width, crop.height))
            val head = Bitmap.createBitmap(bitmap, crop.left, crop.top, crop.width, crop.height)
            // ML Kit takes nothing narrower than 32 pixels.
            val large = Bitmap.createScaledBitmap(
                head,
                (crop.width * scale).roundToInt().coerceAtLeast(32),
                (crop.height * scale).roundToInt().coerceAtLeast(32),
                true,
            )
            val boxes = try {
                faceDetector.process(InputImage.fromBitmap(large, 0)).await().map { face ->
                    val r = face.boundingBox
                    PixelRect(
                        (r.left / scale).roundToInt(), (r.top / scale).roundToInt(),
                        (r.width() / scale).roundToInt(), (r.height() / scale).roundToInt(),
                    )
                }
            } finally {
                if (large !== head) large.recycle()
                if (head !== bitmap) head.recycle()
            }
            val faces = boxes.filter { it.width > crop.width * MIN_FACE_IN_HEAD_CROP }
            found += FaceBoxes.fromTile(crop, faces, bitmap.width, bitmap.height).filter { holds(person, it) }
        }
        // People overlap, so two crops can show the same face.
        return FaceBoxes.addNew(known, found.map(::clip))
    }

    private fun holds(person: Box, face: Box) =
        face.centerX in person.left..person.right && face.centerY in person.top..person.bottom

    /** The person mask: a close-up of each person in turn, or the whole photo when nobody was found. */
    suspend fun outlinePeople(bitmap: Bitmap, people: List<Box>, faces: List<Box>): Mask? =
        withContext(Dispatchers.Default) {
            val w = bitmap.width
            val h = bitmap.height
            val whole = PixelRect(0, 0, w, h)
            val overlooked = faces.filter { f -> people.none { holds(it, f) } }.map { PeopleMask.bodyFor(it) }
            val everyone = (people + overlooked).sortedByDescending { it.width * it.height }
            val mask = if (everyone.isEmpty()) {
                models.outline(bitmap, whole)
            } else {
                val result = PeopleMask(w, h)
                for (person in everyone.take(MAX_PEOPLE)) {
                    ensureActive()
                    val crop = PeopleMask.cropFor(person, w, h)
                    result.add(person, crop, models.outline(bitmap, crop))
                }
                // In a crowd, the small ones at the back share one look at the whole photo.
                if (everyone.size > MAX_PEOPLE) {
                    val rough = models.outline(bitmap, whole)
                    for (person in everyone.drop(MAX_PEOPLE)) result.add(person, whole, rough)
                }
                result.build()
            }
            // Almost nothing marked is more likely noise than a subject, unless someone was detected.
            val coverage = mask.values.count { it > 0.5f }.toFloat() / mask.values.size
            if (coverage < (if (everyone.isEmpty()) 0.01f else 0.001f)) null else mask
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
        FaceBoxes.merge(found).map(::clip).filter { it.width > 0f && it.height > 0f }
    }

    /** Boxes can poke out of the frame for faces at the edge. */
    private fun clip(b: Box) =
        Box(b.left.coerceIn(0f, 1f), b.top.coerceIn(0f, 1f), b.right.coerceIn(0f, 1f), b.bottom.coerceIn(0f, 1f))

    fun close() {
        faceDetector.close()
        models.close()
    }

    companion object {
        /** Smallest face to look for, as a fraction of the image (or tile) width. */
        const val MIN_FACE_SIZE = 0.03f

        /** Below this size tiles would be too small to add anything. */
        const val MIN_TILED_EDGE = 800

        /** People looked at one by one; anyone beyond that is outlined from the whole photo. */
        const val MAX_PEOPLE = 12

        /** Head crops are enlarged to this many pixels before looking for a face. */
        private const val HEAD_EDGE = 480f

        /** Head crops smaller than this, in pixels, hold no recognizable face. */
        private const val MIN_HEAD_CROP = 24

        /** A "face" smaller than this share of a head crop is a pattern on a shirt or wall. */
        private const val MIN_FACE_IN_HEAD_CROP = 0.15f
    }
}
