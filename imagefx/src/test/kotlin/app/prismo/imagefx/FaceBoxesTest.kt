package app.prismo.imagefx

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FaceBoxesTest {

    @Test
    fun tilesCoverThePhotoAndOverlap() {
        val tiles = FaceBoxes.tiles(1440, 1080)
        assertEquals(4, tiles.size)
        // Every pixel is in some tile.
        for (y in 0 until 1080 step 7) for (x in 0 until 1440 step 7) {
            assertTrue(tiles.any { x >= it.left && x < it.right && y >= it.top && y < it.bottom }, "($x, $y) uncovered")
        }
        // A face up to a quarter tile wide fits whole in some tile, wherever it is.
        val face = tiles[0].width / 4 - 2
        for (x in 0 until 1440 - face step 13) {
            assertTrue(tiles.any { x >= it.left && x + face <= it.right }, "face at x=$x is cut in every tile")
        }
        assertTrue(tiles.all { it.right <= 1440 && it.bottom <= 1080 })
    }

    @Test
    fun boxesCutByAnInnerTileEdgeAreDropped() {
        val tiles = FaceBoxes.tiles(1000, 1000)
        val topLeft = tiles[0]
        val boxes = listOf(
            PixelRect(100, 100, 40, 40), // whole face inside the tile
            PixelRect(topLeft.width - 30, 200, 30, 40), // cut by the tile's right edge
            PixelRect(0, 300, 30, 40), // at the photo's own left edge: keep
        )
        val out = FaceBoxes.fromTile(topLeft, boxes, 1000, 1000)
        assertEquals(2, out.size)
        assertEquals(0.1f, out[0].left, 1e-4f)
    }

    @Test
    fun tileCoordinatesMapBackToThePhoto() {
        val tile = PixelRect(500, 400, 600, 500)
        val out = FaceBoxes.fromTile(tile, listOf(PixelRect(50, 60, 40, 40)), 1200, 1000)
        assertEquals(Box(550 / 1200f, 460 / 1000f, 590 / 1200f, 500 / 1000f), out.single())
    }

    @Test
    fun mergeKeepsDistinctFacesAndJoinsDuplicates() {
        val a = Box(0.10f, 0.10f, 0.20f, 0.20f)
        val aAgain = Box(0.105f, 0.102f, 0.205f, 0.198f) // same face from another tile
        val aSmall = Box(0.12f, 0.12f, 0.18f, 0.18f) // same face, found smaller at low resolution
        val b = Box(0.21f, 0.10f, 0.31f, 0.20f) // the neighbour, touching but separate
        val merged = FaceBoxes.merge(listOf(aSmall, a, b, aAgain))
        assertEquals(2, merged.size)
        assertTrue(merged.any { FaceBoxes.overlap(it, a) > 0.9f })
        assertTrue(merged.any { FaceBoxes.overlap(it, b) > 0.9f })
    }
}
