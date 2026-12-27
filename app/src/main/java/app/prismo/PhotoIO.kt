package app.prismo

import android.content.ContentResolver
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.ExifInterface
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import app.prismo.imagefx.Image
import app.prismo.imagefx.StampDate
import kotlin.math.max
import kotlin.math.roundToInt

/** Decoding photos into [Image]s and saving results to the gallery. */
object PhotoIO {

    /** Decodes [uri] so its long edge is at most [maxEdge]. EXIF rotation is applied by the decoder. */
    fun decode(resolver: ContentResolver, uri: Uri, maxEdge: Int): Bitmap {
        val source = ImageDecoder.createSource(resolver, uri)
        val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val w = info.size.width
            val h = info.size.height
            val longEdge = max(w, h)
            if (longEdge > maxEdge) {
                val scale = maxEdge.toFloat() / longEdge
                decoder.setTargetSize(max(1, (w * scale).roundToInt()), max(1, (h * scale).roundToInt()))
            }
        }
        // HDR or wide-gamut photos may decode to other configs; the effects need 8-bit ARGB.
        return if (bitmap.config == Bitmap.Config.ARGB_8888) bitmap else bitmap.copy(Bitmap.Config.ARGB_8888, false)
    }

    /** When the photo was taken, from its EXIF data, or null if it doesn't say. */
    fun captureDate(resolver: ContentResolver, uri: Uri): StampDate? = try {
        resolver.openInputStream(uri)?.use { input ->
            val exif = ExifInterface(input)
            val raw = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                ?: exif.getAttribute(ExifInterface.TAG_DATETIME)
            // Format: "yyyy:MM:dd HH:mm:ss".
            val parts = raw?.split(':', ' ')?.mapNotNull { it.trim().toIntOrNull() }
            if (parts != null && parts.size >= 5 && parts[0] > 1900 && parts[1] in 1..12 && parts[2] in 1..31) {
                StampDate(parts[0], parts[1], parts[2], parts[3], parts[4])
            } else {
                null
            }
        }
    } catch (e: Exception) {
        null
    }

    fun Bitmap.toImage(): Image {
        val pixels = IntArray(width * height)
        getPixels(pixels, 0, width, 0, 0, width, height)
        return Image(width, height, pixels)
    }

    fun Image.toBitmap(): Bitmap = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)

    /** Saves the photo into Pictures/Prismo and returns its content URI. */
    fun saveToGallery(
        resolver: ContentResolver,
        bitmap: Bitmap,
        format: ExportFormat = ExportFormat.JPEG,
        quality: Int = 95,
    ): Uri {
        val name = "Prismo_${System.currentTimeMillis()}.${format.extension}"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, format.mimeType)
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Prismo")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("Could not create the gallery entry")
        try {
            resolver.openOutputStream(uri).use { out ->
                requireNotNull(out) { "Could not open the gallery entry" }
                check(bitmap.compress(format.compressFormat, quality, out)) { "${format.label} encoding failed" }
            }
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        return uri
    }
}
