package app.prismo.imagefx

import kotlin.math.max
import kotlin.math.min

/**
 * An opaque ARGB_8888 image held as a plain int array, so every effect in this
 * module is pure Kotlin and can run (and be tested) without Android.
 */
class Image(val width: Int, val height: Int, val pixels: IntArray = IntArray(width * height)) {
    init {
        require(width > 0 && height > 0) { "Image must not be empty" }
        require(pixels.size == width * height) { "Pixel count does not match ${width}x$height" }
    }

    val longEdge: Int get() = max(width, height)

    fun copy(): Image = Image(width, height, pixels.copyOf())

    operator fun get(x: Int, y: Int): Int = pixels[y * width + x]
}

/**
 * A per-pixel weight in 0..1 at any resolution. For the person mask, 1 means
 * "person" (kept sharp) and 0 means "background".
 */
class Mask(val width: Int, val height: Int, val values: FloatArray = FloatArray(width * height)) {
    init {
        require(values.size == width * height) { "Mask size does not match ${width}x$height" }
    }
}

/** A rectangle in normalized coordinates (0..1 of the image's width and height). */
data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f

    companion object {
        /** Builds a normalized box from pixel coordinates in an image of the given size. */
        fun fromPixels(left: Float, top: Float, right: Float, bottom: Float, imageWidth: Int, imageHeight: Int) = Box(
            left / imageWidth, top / imageHeight, right / imageWidth, bottom / imageHeight,
        )
    }
}

/** What on-device detection found in the photo. All coordinates are normalized. */
data class Analysis(
    val faces: List<Box> = emptyList(),
    val personMask: Mask? = null,
    /** The faces to hide: all of them unless the user chose to show some. */
    val hiddenFaces: List<Box> = faces,
    /** Areas the user drew to be hidden, covered exactly as drawn. */
    val hiddenAreas: List<Box> = emptyList(),
    /** Where the eyes of each face are, in the order of [faces]. */
    val eyes: List<EyeBand> = faces.map { EyeBand.estimate(it) },
    /** The eyes of [hiddenFaces]. */
    val hiddenEyes: List<EyeBand> = eyes,
)

// ---- Packed-pixel helpers -------------------------------------------------

internal inline fun red(p: Int): Int = (p shr 16) and 0xFF
internal inline fun green(p: Int): Int = (p shr 8) and 0xFF
internal inline fun blue(p: Int): Int = p and 0xFF

internal inline fun rgb(r: Int, g: Int, b: Int): Int =
    (0xFF shl 24) or (clamp255(r) shl 16) or (clamp255(g) shl 8) or clamp255(b)

internal inline fun clamp255(v: Int): Int = if (v < 0) 0 else if (v > 255) 255 else v

internal inline fun clamp01(v: Float): Float = if (v < 0f) 0f else if (v > 1f) 1f else v

internal inline fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

internal fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
    val t = clamp01((x - edge0) / (edge1 - edge0))
    return t * t * (3f - 2f * t)
}

internal inline fun luma(r: Float, g: Float, b: Float): Float = 0.2126f * r + 0.7152f * g + 0.0722f * b

/** Linear mix of two packed pixels, t in 0..1 (0 = a, 1 = b). */
internal fun mixPixel(a: Int, b: Int, t: Float): Int {
    if (t <= 0f) return a
    if (t >= 1f) return b
    val ti = (t * 256f).toInt()
    val si = 256 - ti
    return rgb(
        (red(a) * si + red(b) * ti) shr 8,
        (green(a) * si + green(b) * ti) shr 8,
        (blue(a) * si + blue(b) * ti) shr 8,
    )
}

/** Stable pseudo-random value in 0..1 for a pixel cell, so grain does not flicker between renders. */
internal fun hash01(x: Int, y: Int, seed: Int): Float {
    var h = x * 374761393 + y * 668265263 + seed * 1442695041
    h = (h xor (h ushr 13)) * 1274126177
    h = h xor (h ushr 16)
    return (h and 0xFFFFFF) / 16777215f
}

internal fun clampInt(v: Int, lo: Int, hi: Int): Int = min(max(v, lo), hi)
