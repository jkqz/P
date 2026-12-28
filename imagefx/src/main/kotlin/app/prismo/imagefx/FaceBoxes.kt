package app.prismo.imagefx

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A rectangle in pixels. */
data class PixelRect(val left: Int, val top: Int, val width: Int, val height: Int) {
    val right: Int get() = left + width
    val bottom: Int get() = top + height
}

/**
 * Helpers for finding small faces. Face detectors shrink the photo before they
 * look, so in a group shot each face is only a few pixels wide and gets missed.
 * Running the detector again on overlapping tiles gives every face more pixels;
 * the boxes from all passes are then merged.
 */
object FaceBoxes {

    /**
     * Overlapping [grid] x [grid] tiles covering a [width] x [height] photo. Neighbouring
     * tiles share [overlap] of a tile, so any face smaller than that lies whole in some tile.
     */
    fun tiles(width: Int, height: Int, grid: Int = 2, overlap: Float = 0.25f): List<PixelRect> {
        require(grid >= 1)
        if (grid == 1) return listOf(PixelRect(0, 0, width, height))
        // n tiles of size t with overlap o*t: n*t - (n-1)*o*t = size.
        val tw = (width / (grid - (grid - 1) * overlap)).roundToInt().coerceAtMost(width)
        val th = (height / (grid - (grid - 1) * overlap)).roundToInt().coerceAtMost(height)
        val out = ArrayList<PixelRect>()
        for (j in 0 until grid) for (i in 0 until grid) {
            val left = (width - tw) * i / (grid - 1)
            val top = (height - th) * j / (grid - 1)
            out.add(PixelRect(left, top, tw, th))
        }
        return out
    }

    /**
     * Turns face boxes found inside [tile] (in the tile's own pixels) into normalized
     * boxes of the whole photo. Boxes cut off by an inner tile edge are dropped,
     * because a neighbouring tile holds the whole face.
     */
    fun fromTile(
        tile: PixelRect,
        boxes: List<PixelRect>,
        imageWidth: Int,
        imageHeight: Int,
    ): List<Box> {
        val margin = max(2, min(tile.width, tile.height) / 100)
        return boxes.filter { b ->
            val cutLeft = tile.left > 0 && b.left <= margin
            val cutTop = tile.top > 0 && b.top <= margin
            val cutRight = tile.right < imageWidth && b.right >= tile.width - margin
            val cutBottom = tile.bottom < imageHeight && b.bottom >= tile.height - margin
            !(cutLeft || cutTop || cutRight || cutBottom)
        }.map { b ->
            Box.fromPixels(
                (tile.left + b.left).toFloat(), (tile.top + b.top).toFloat(),
                (tile.left + b.right).toFloat(), (tile.top + b.bottom).toFloat(),
                imageWidth, imageHeight,
            )
        }
    }

    /**
     * Merges detections of the same face from several passes. Boxes that overlap a
     * lot are one face; the larger box wins, since a face seen at low resolution
     * tends to come out smaller. Overlap is measured against the smaller box, so a
     * box inside another counts as the same face.
     */
    fun merge(boxes: List<Box>, threshold: Float = 0.35f): List<Box> {
        val sorted = boxes.sortedByDescending { it.width * it.height }
        val kept = ArrayList<Box>()
        for (b in sorted) {
            if (kept.none { overlap(it, b) > threshold }) kept.add(b)
        }
        return kept
    }

    /** Appends those of [extra] that are not among [known] yet; the known faces keep their place and size. */
    fun addNew(known: List<Box>, extra: List<Box>, threshold: Float = 0.35f): List<Box> {
        val out = ArrayList(known)
        for (b in merge(extra, threshold)) if (out.none { overlap(it, b) > threshold }) out.add(b)
        return out
    }

    /** Intersection over the smaller box's area: 1 when one box sits inside the other. */
    internal fun overlap(a: Box, b: Box): Float {
        val iw = min(a.right, b.right) - max(a.left, b.left)
        val ih = min(a.bottom, b.bottom) - max(a.top, b.top)
        if (iw <= 0f || ih <= 0f) return 0f
        val smaller = min(a.width * a.height, b.width * b.height)
        return if (smaller <= 0f) 0f else iw * ih / smaller
    }
}
