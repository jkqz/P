package app.prismo.imagefx

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * The strip across a face that holds both eyes. It is stored as three normalized points
 * (its centre, the middle of one short side and the middle of one long side), so it can
 * be turned, mirrored and cropped along with the photo.
 */
data class EyeBand(
    val centerX: Float, val centerY: Float,
    val endX: Float, val endY: Float,
    val edgeX: Float, val edgeY: Float,
) {
    /** The band in pixels: its centre, its direction (a unit vector) and half its size. */
    class Pixels(val cx: Float, val cy: Float, val ux: Float, val uy: Float, val halfLength: Float, val halfHeight: Float)

    /** [size] 0..1 goes from a narrow strip to one that takes in the brows and temples; 0.5 is the band as measured. */
    fun pixels(width: Int, height: Int, size: Float = 0.5f): Pixels {
        val ex = (endX - centerX) * width
        val ey = (endY - centerY) * height
        val hx = (edgeX - centerX) * width
        val hy = (edgeY - centerY) * height
        val length = max(1e-3f, sqrt(ex * ex + ey * ey))
        val high = sqrt(hx * hx + hy * hy)
        return Pixels(
            centerX * width, centerY * height, ex / length, ey / length,
            max(1f, length * (0.8f + 0.4f * size)), max(1f, high * (0.6f + 0.8f * size)),
        )
    }

    /** Moves all three points with [move], which maps normalized coordinates. */
    fun map(move: (Float, Float) -> Pair<Float, Float>): EyeBand {
        val (cx, cy) = move(centerX, centerY)
        val (ex, ey) = move(endX, endY)
        val (hx, hy) = move(edgeX, edgeY)
        return EyeBand(cx, cy, ex, ey, hx, hy)
    }

    companion object {
        /** Half the band's length and height, in distances between the pupils. */
        private const val HALF_LENGTH = 1.05f
        private const val HALF_HEIGHT = 0.36f

        /** Pupil distance of a face seen from the front, as a share of the detector's box. */
        private const val PUPILS_TO_FACE = 0.38f

        /**
         * The band through two pupils at ([ax], [ay]) and ([bx], [by]) (normalized) of the
         * face in [face], in a photo of [width] x [height] pixels.
         */
        fun through(ax: Float, ay: Float, bx: Float, by: Float, face: Box, width: Int, height: Int): EyeBand {
            val dx = (bx - ax) * width
            val dy = (by - ay) * height
            val d = sqrt(dx * dx + dy * dy)
            // Turned to the side the pupils move together, but the eyes stay as large as before.
            val facing = PUPILS_TO_FACE * min(face.width * width, face.height * height)
            val unit = max(d, facing)
            if (d < 0.25f * facing) return at((ax + bx) / 2f, (ay + by) / 2f, face)
            val ux = dx / d
            val uy = dy / d
            val cx = (ax + bx) / 2f * width
            val cy = (ay + by) / 2f * height
            return EyeBand(
                cx / width, cy / height,
                (cx + ux * unit * HALF_LENGTH) / width, (cy + uy * unit * HALF_LENGTH) / height,
                (cx - uy * unit * HALF_HEIGHT) / width, (cy + ux * unit * HALF_HEIGHT) / height,
            )
        }

        /** For a face with only one eye in view, at ([x], [y]): level, and across the whole face. */
        fun at(x: Float, y: Float, face: Box): EyeBand {
            val half = max(x - face.left, face.right - x).coerceIn(face.width * 0.5f, face.width)
            return EyeBand(x, y, x + half, y, x, y + face.height * 0.15f)
        }

        /**
         * A guess for a face whose eyes were not found: level, where eyes sit in an upright
         * face, and taller than a measured band to make up for not knowing.
         */
        fun estimate(face: Box): EyeBand {
            val y = face.top + face.height * 0.4f
            return EyeBand(face.centerX, y, face.centerX + face.width * 0.5f, y, face.centerX, y + face.height * 0.18f)
        }
    }
}
