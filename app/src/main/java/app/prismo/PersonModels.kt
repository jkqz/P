package app.prismo

import android.content.Context
import android.graphics.Bitmap
import app.prismo.imagefx.Mask
import app.prismo.imagefx.PersonBox
import app.prismo.imagefx.PersonDetection
import app.prismo.imagefx.PixelRect
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.roundToInt

/** What a close-up shows, point by point: how likely it is a person at all, and how likely it is their face. */
class Outline(val person: Mask, val face: Mask)

/**
 * The two on-device models behind the person cutout, both from Google's MediaPipe
 * (Apache 2.0): EfficientDet-Lite2 finds the people, the multiclass selfie model
 * outlines one of them at a time. Models load on first use. Calls block, so make them
 * off the main thread; they run one at a time.
 */
class PersonModels(private val context: Context) : AutoCloseable {

    private var closed = false
    private var detector: Interpreter? = null
    private var segmenter: Interpreter? = null

    private val anchors by lazy { PersonDetection.anchors(DETECTOR_SIZE) }

    /** Everyone in the photo, most certain first. */
    @Synchronized
    fun findPeople(photo: Bitmap): List<PersonBox> {
        val model = detector ?: load("models/person_detector.tflite").also { detector = it }
        val scale = DETECTOR_SIZE.toFloat() / max(photo.width, photo.height)
        val w = (photo.width * scale).roundToInt().coerceIn(1, DETECTOR_SIZE)
        val h = (photo.height * scale).roundToInt().coerceIn(1, DETECTOR_SIZE)
        val pixels = pixelsOf(photo, w, h)
        val input = buffer(DETECTOR_SIZE * DETECTOR_SIZE * 3)
        for (y in 0 until DETECTOR_SIZE) for (x in 0 until DETECTOR_SIZE) {
            // Grey fills whatever the photo's shape leaves free.
            val p = if (x < w && y < h) pixels[y * w + x] else 0x7F7F7F
            input.put((p shr 16).toByte()).put((p shr 8).toByte()).put(p.toByte())
        }
        input.rewind()

        val outputs = HashMap<Int, Any>()
        var scores: ByteBuffer? = null
        var offsets: ByteBuffer? = null
        for (i in 0 until model.outputTensorCount) {
            val shape = model.getOutputTensor(i).shape()
            val b = buffer(shape.fold(4) { a, d -> a * d })
            if (shape.last() == 4) offsets = b else scores = b
            outputs[i] = b
        }
        model.runForMultipleInputsOutputs(arrayOf<Any>(input), outputs)

        val n = anchors.size / 4
        val allScores = scores!!.apply { rewind() }.asFloatBuffer()
        val classes = allScores.capacity() / n
        // Class 0 is "person"; the other 89 are of no use here.
        val person = FloatArray(n) { allScores.get(it * classes) }
        val shifts = FloatArray(n * 4).also { offsets!!.apply { rewind() }.asFloatBuffer().get(it) }
        return PersonDetection.decode(person, 1, shifts, anchors, w.toFloat(), h.toFloat())
    }

    /** Marks the person in [crop] (skin, hair, clothes and things worn) and the skin of their face. */
    @Synchronized
    fun outline(photo: Bitmap, crop: PixelRect): Outline {
        val model = segmenter ?: load("models/person_segmenter.tflite").also { segmenter = it }
        val part = if (crop.width == photo.width && crop.height == photo.height) {
            photo
        } else {
            Bitmap.createBitmap(photo, crop.left, crop.top, crop.width, crop.height)
        }
        val n = SEGMENTER_SIZE
        val pixels = try {
            pixelsOf(part, n, n)
        } finally {
            if (part !== photo) part.recycle()
        }
        // The model is a little unsure in a different way when it sees the mirror image,
        // so the average of both is steadier along the outline.
        val straight = outlineOnce(model, pixels, mirrored = false)
        val mirrored = outlineOnce(model, pixels, mirrored = true)
        fun average(a: FloatArray, b: FloatArray) = Mask(n, n, FloatArray(n * n) { i -> (a[i] + b[i]) / 2f })
        return Outline(average(straight.first, mirrored.first), average(straight.second, mirrored.second))
    }

    /** Person and face likelihoods, always the right way round. */
    private fun outlineOnce(model: Interpreter, pixels: IntArray, mirrored: Boolean): Pair<FloatArray, FloatArray> {
        val n = SEGMENTER_SIZE
        fun at(i: Int) = if (mirrored) i - i % n + (n - 1 - i % n) else i
        val input = buffer(n * n * 3 * 4)
        for (i in 0 until n * n) {
            val p = pixels[at(i)]
            input.putFloat(((p shr 16) and 0xFF) / 127.5f - 1f)
            input.putFloat(((p shr 8) and 0xFF) / 127.5f - 1f)
            input.putFloat((p and 0xFF) / 127.5f - 1f)
        }
        input.rewind()
        val output = buffer(n * n * SEGMENTER_CLASSES * 4)
        model.run(input, output)
        output.rewind()
        val logits = FloatArray(n * n * SEGMENTER_CLASSES).also { output.asFloatBuffer().get(it) }
        val person = FloatArray(n * n)
        val face = FloatArray(n * n)
        for (i in 0 until n * n) {
            // Softmax; class 0 is the background, so the person is everything else.
            val o = at(i) * SEGMENTER_CLASSES
            var others = 0f
            for (c in 1 until SEGMENTER_CLASSES) others += exp(logits[o + c] - logits[o])
            person[i] = others / (1f + others)
            face[i] = exp(logits[o + FACE_SKIN] - logits[o]) / (1f + others)
        }
        return person to face
    }

    /** The bitmap at [w] x [h]. Halves it first while it is far too big, so no pixels are skipped. */
    private fun pixelsOf(bitmap: Bitmap, w: Int, h: Int): IntArray {
        var b = bitmap
        while (b.width != w || b.height != h) {
            val nw = if (b.width >= w * 2) (b.width + 1) / 2 else w
            val nh = if (b.height >= h * 2) (b.height + 1) / 2 else h
            val next = Bitmap.createScaledBitmap(b, nw, nh, true)
            if (b !== bitmap && next !== b) b.recycle()
            b = next
        }
        val pixels = IntArray(w * h)
        b.getPixels(pixels, 0, w, 0, 0, w, h)
        if (b !== bitmap) b.recycle()
        return pixels
    }

    private fun load(asset: String): Interpreter {
        check(!closed) { "Models are closed" }
        val model = context.assets.openFd(asset).use { fd ->
            FileInputStream(fd.fileDescriptor).use {
                it.channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
            }
        }
        return Interpreter(model, Interpreter.Options().setNumThreads(THREADS))
    }

    private fun buffer(bytes: Int): ByteBuffer = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder())

    @Synchronized
    override fun close() {
        closed = true
        detector?.close()
        segmenter?.close()
        detector = null
        segmenter = null
    }

    private companion object {
        const val DETECTOR_SIZE = 448
        const val SEGMENTER_SIZE = 256
        const val SEGMENTER_CLASSES = 6
        const val FACE_SKIN = 3

        /** The Galaxy S24 Ultra has six fast cores; four leave room for face detection next to this. */
        const val THREADS = 4
    }
}
