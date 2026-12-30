package app.prismo.imagefx

/**
 * A 5x7 bitmap font for on-screen-display text: camcorder stamps, viewfinder
 * readouts and film edge markings. Glyphs are drawn as solid blocks, so the text
 * stays crisp at any photo size.
 */
internal object PixelFont {
    const val GLYPH_W = 5
    const val GLYPH_H = 7

    private val glyphs: Map<Char, Array<String>> = mapOf(
        '0' to arrayOf(".###.", "#...#", "#..##", "#.#.#", "##..#", "#...#", ".###."),
        '1' to arrayOf("..#..", ".##..", "..#..", "..#..", "..#..", "..#..", ".###."),
        '2' to arrayOf(".###.", "#...#", "....#", "...#.", "..#..", ".#...", "#####"),
        '3' to arrayOf("#####", "...#.", "..#..", "...#.", "....#", "#...#", ".###."),
        '4' to arrayOf("...#.", "..##.", ".#.#.", "#..#.", "#####", "...#.", "...#."),
        '5' to arrayOf("#####", "#....", "####.", "....#", "....#", "#...#", ".###."),
        '6' to arrayOf("..##.", ".#...", "#....", "####.", "#...#", "#...#", ".###."),
        '7' to arrayOf("#####", "....#", "...#.", "..#..", ".#...", ".#...", ".#..."),
        '8' to arrayOf(".###.", "#...#", "#...#", ".###.", "#...#", "#...#", ".###."),
        '9' to arrayOf(".###.", "#...#", "#...#", ".####", "....#", "...#.", ".##.."),
        'A' to arrayOf(".###.", "#...#", "#...#", "#####", "#...#", "#...#", "#...#"),
        'B' to arrayOf("####.", "#...#", "#...#", "####.", "#...#", "#...#", "####."),
        'C' to arrayOf(".###.", "#...#", "#....", "#....", "#....", "#...#", ".###."),
        'D' to arrayOf("###..", "#..#.", "#...#", "#...#", "#...#", "#..#.", "###.."),
        'E' to arrayOf("#####", "#....", "#....", "####.", "#....", "#....", "#####"),
        'F' to arrayOf("#####", "#....", "#....", "####.", "#....", "#....", "#...."),
        'G' to arrayOf(".###.", "#...#", "#....", "#.###", "#...#", "#...#", ".####"),
        'H' to arrayOf("#...#", "#...#", "#...#", "#####", "#...#", "#...#", "#...#"),
        'I' to arrayOf(".###.", "..#..", "..#..", "..#..", "..#..", "..#..", ".###."),
        'J' to arrayOf("..###", "...#.", "...#.", "...#.", "...#.", "#..#.", ".##.."),
        'K' to arrayOf("#...#", "#..#.", "#.#..", "##...", "#.#..", "#..#.", "#...#"),
        'L' to arrayOf("#....", "#....", "#....", "#....", "#....", "#....", "#####"),
        'M' to arrayOf("#...#", "##.##", "#.#.#", "#.#.#", "#...#", "#...#", "#...#"),
        'N' to arrayOf("#...#", "#...#", "##..#", "#.#.#", "#..##", "#...#", "#...#"),
        'O' to arrayOf(".###.", "#...#", "#...#", "#...#", "#...#", "#...#", ".###."),
        'P' to arrayOf("####.", "#...#", "#...#", "####.", "#....", "#....", "#...."),
        'Q' to arrayOf(".###.", "#...#", "#...#", "#...#", "#.#.#", "#..#.", ".##.#"),
        'R' to arrayOf("####.", "#...#", "#...#", "####.", "#.#..", "#..#.", "#...#"),
        'S' to arrayOf(".####", "#....", "#....", ".###.", "....#", "....#", "####."),
        'T' to arrayOf("#####", "..#..", "..#..", "..#..", "..#..", "..#..", "..#.."),
        'U' to arrayOf("#...#", "#...#", "#...#", "#...#", "#...#", "#...#", ".###."),
        'V' to arrayOf("#...#", "#...#", "#...#", "#...#", "#...#", ".#.#.", "..#.."),
        'W' to arrayOf("#...#", "#...#", "#...#", "#.#.#", "#.#.#", "#.#.#", ".#.#."),
        'X' to arrayOf("#...#", "#...#", ".#.#.", "..#..", ".#.#.", "#...#", "#...#"),
        'Y' to arrayOf("#...#", "#...#", ".#.#.", "..#..", "..#..", "..#..", "..#.."),
        'Z' to arrayOf("#####", "....#", "...#.", "..#..", ".#...", "#....", "#####"),
        // Lowercase exists only for the app's name; other letters fall back to capitals.
        'p' to arrayOf(".....", ".....", "####.", "#...#", "####.", "#....", "#...."),
        'r' to arrayOf(".....", ".....", "#.##.", "##..#", "#....", "#....", "#...."),
        'z' to arrayOf(".....", ".....", "#####", "...#.", "..#..", ".#...", "#####"),
        'm' to arrayOf(".....", ".....", "##.#.", "#.#.#", "#.#.#", "#.#.#", "#.#.#"),
        ':' to arrayOf(".....", "..#..", "..#..", ".....", "..#..", "..#..", "....."),
        '.' to arrayOf(".....", ".....", ".....", ".....", ".....", ".##..", ".##.."),
        '-' to arrayOf(".....", ".....", ".....", "#####", ".....", ".....", "....."),
        '\'' to arrayOf("..#..", "..#..", ".#...", ".....", ".....", ".....", "....."),
        '/' to arrayOf("....#", "....#", "...#.", "..#..", ".#...", "#....", "#...."),
        // A solid play triangle.
        '>' to arrayOf("#....", "##...", "###..", "####.", "###..", "##...", "#...."),
        // A solid record dot.
        '*' to arrayOf(".....", ".###.", "#####", "#####", "#####", ".###.", "....."),
        ' ' to arrayOf(".....", ".....", ".....", ".....", ".....", ".....", "....."),
    )

    /** Width in font pixels of [text], with one pixel of spacing between glyphs. */
    fun width(text: String): Int = if (text.isEmpty()) 0 else text.length * (GLYPH_W + 1) - 1

    /**
     * Rasterises [text] into [mask] (row-major, [maskW] wide) with its top-left corner
     * at (x, y) and each font pixel drawn as a [scale]-sized block. With [vertical]
     * the text runs top to bottom, rotated a quarter turn clockwise.
     */
    fun draw(
        mask: FloatArray, maskW: Int, maskH: Int, text: String,
        x: Int, y: Int, scale: Int, vertical: Boolean = false,
    ) {
        var pen = 0
        for (ch in text) {
            val glyph = glyphs[ch] ?: glyphs[ch.uppercaseChar()] ?: glyphs.getValue(' ')
            for (gy in 0 until GLYPH_H) for (gx in 0 until GLYPH_W) {
                if (glyph[gy][gx] != '#') continue
                // Horizontal: column = pen + gx, row = gy. Vertical: rotate clockwise.
                val px = if (vertical) x + (GLYPH_H - 1 - gy) * scale else x + (pen + gx) * scale
                val py = if (vertical) y + (pen + gx) * scale else y + gy * scale
                fillBlock(mask, maskW, maskH, px, py, scale)
            }
            pen += GLYPH_W + 1
        }
    }

    /** Whether font pixel ([x], [y]) of [text], counted from its top-left corner, is inked. */
    fun covers(text: String, x: Int, y: Int): Boolean {
        if (x < 0 || y !in 0 until GLYPH_H) return false
        val ch = text.getOrNull(x / (GLYPH_W + 1)) ?: return false
        val glyph = glyphs[ch] ?: return false
        return glyph[y].getOrNull(x % (GLYPH_W + 1)) == '#'
    }

    private fun fillBlock(mask: FloatArray, w: Int, h: Int, x0: Int, y0: Int, size: Int) {
        for (y in maxOf(0, y0) until minOf(h, y0 + size)) {
            val row = y * w
            for (x in maxOf(0, x0) until minOf(w, x0 + size)) mask[row + x] = 1f
        }
    }
}
