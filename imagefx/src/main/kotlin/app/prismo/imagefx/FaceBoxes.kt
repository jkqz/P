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

    /**
     * The face of [person] according to [skin], a mask over [crop] of how likely each point is
     * facial skin: the box around its largest patch that lies on the person, or null. Unlike a
     * face detector this needs no eyes or mouth, so it finds faces that are turned or half covered.
     */
    fun fromSkin(person: Box, crop: PixelRect, skin: Mask, imageWidth: Int, imageHeight: Int): Box? {
        val w = skin.width
        val seen = BooleanArray(w * skin.height)
        val stack = IntArray(w * skin.height)
        var best: Box? = null
        var bestSize = MIN_SKIN_CELLS - 1
        for (start in seen.indices) {
            if (seen[start] || skin.values[start] <= SKIN_THRESHOLD) continue
            var top = 0
            var size = 0
            var x0 = w
            var y0 = skin.height
            var x1 = 0
            var y1 = 0
            stack[top++] = start
            seen[start] = true
            while (top > 0) {
                val i = stack[--top]
                val x = i % w
                val y = i / w
                size++
                x0 = min(x0, x); x1 = max(x1, x + 1)
                y0 = min(y0, y); y1 = max(y1, y + 1)
                fun visit(j: Int) {
                    if (!seen[j] && skin.values[j] > SKIN_THRESHOLD) {
                        seen[j] = true
                        stack[top++] = j
                    }
                }
                if (x > 0) visit(i - 1)
                if (x < w - 1) visit(i + 1)
                if (y > 0) visit(i - w)
                if (y < skin.height - 1) visit(i + w)
            }
            if (size <= bestSize) continue
            val sx = crop.width.toFloat() / w
            val sy = crop.height.toFloat() / skin.height
            val box = Box.fromPixels(
                crop.left + x0 * sx, crop.top + y0 * sy, crop.left + x1 * sx, crop.top + y1 * sy,
                imageWidth, imageHeight,
            )
            if (box.centerX in person.left..person.right && box.centerY in person.top..person.bottom) {
                best = box
                bestSize = size
            }
        }
        return best
    }

    private const val SKIN_THRESHOLD = 0.5f

    /** Smaller patches, out of 256 x 256, are specks. */
    private const val MIN_SKIN_CELLS = 40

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
