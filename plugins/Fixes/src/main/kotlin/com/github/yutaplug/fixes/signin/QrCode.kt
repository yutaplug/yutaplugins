package com.github.yutaplug.fixes.signin

/**
 * Makes QR codes for short links. Discord 126.21 can only read them. Always version 4 (33 by 33) with the lowest error
 * correction, which holds [MAX_BYTES] bytes; a login link has 66.
 *
 * `while` and `repeat` instead of ranges: Discord's own copy of Kotlin's ranges is slow (see CLAUDE.md).
 */
internal object QrCode {
    const val SIZE = 33
    const val MAX_BYTES = 78

    private const val DATA_WORDS = 80
    private const val CHECK_WORDS = 20

    /** The centre of the small square that helps cameras with tilted codes. */
    private const val ALIGNMENT = 26

    /** [text] as rows of squares, true for dark. The empty border around it (4 squares) isn't included. */
    fun encode(text: String): Array<BooleanArray> {
        val data = dataWords(text.toByteArray(Charsets.UTF_8))
        val words = data + checkWords(data)
        var best: Grid? = null
        var lowest = Int.MAX_VALUE
        // Each mask flips other squares. The one with the fewest confusing patterns is the easiest to scan.
        repeat(8) { mask ->
            val grid = Grid()
            grid.drawFormat(mask)
            grid.drawWords(words, mask)
            val penalty = penaltyOf(grid.dark)
            if (penalty < lowest) {
                lowest = penalty
                best = grid
            }
        }
        return best!!.dark
    }

    // region words

    private fun dataWords(bytes: ByteArray): IntArray {
        require(bytes.size <= MAX_BYTES) { "Too long for a QR code: ${bytes.size} bytes" }
        val words = IntArray(DATA_WORDS)
        var at = 0
        fun put(value: Int, bits: Int) {
            var bit = bits - 1
            while (bit >= 0) {
                if ((value shr bit) and 1 == 1) words[at shr 3] = words[at shr 3] or (0x80 shr (at and 7))
                at++
                bit--
            }
        }
        // 4: plain bytes, then how many.
        put(4, 4)
        put(bytes.size, 8)
        for (byte in bytes) put(byte.toInt() and 0xFF, 8)
        // Four zeros end it, which fill up the last half word, and the rest is filled with these two in turn.
        put(0, 4)
        var filler = 0xEC
        while (at < DATA_WORDS * 8) {
            put(filler, 8)
            filler = filler xor (0xEC xor 0x11)
        }
        return words
    }

    /** Reed-Solomon: the remainder of dividing the data by a polynomial, in the field QR codes calculate in. */
    private fun checkWords(data: IntArray): IntArray {
        val divisor = IntArray(CHECK_WORDS)
        divisor[CHECK_WORDS - 1] = 1
        var root = 1
        repeat(CHECK_WORDS) {
            repeat(CHECK_WORDS) { i ->
                divisor[i] = multiply(divisor[i], root) xor (if (i + 1 < CHECK_WORDS) divisor[i + 1] else 0)
            }
            root = multiply(root, 2)
        }
        val rest = IntArray(CHECK_WORDS)
        for (word in data) {
            val factor = word xor rest[0]
            System.arraycopy(rest, 1, rest, 0, CHECK_WORDS - 1)
            rest[CHECK_WORDS - 1] = 0
            repeat(CHECK_WORDS) { i -> rest[i] = rest[i] xor multiply(divisor[i], factor) }
        }
        return rest
    }

    private fun multiply(a: Int, b: Int): Int {
        var result = 0
        var bit = 7
        while (bit >= 0) {
            result = (result shl 1) xor ((result shr 7) * 0x11D)
            if ((b shr bit) and 1 == 1) result = result xor a
            bit--
        }
        return result
    }

    // endregion

    private class Grid {
        val dark = Array(SIZE) { BooleanArray(SIZE) }

        /** The squares that aren't data. */
        private val taken = Array(SIZE) { BooleanArray(SIZE) }

        init {
            repeat(SIZE) { i ->
                set(6, i, i and 1 == 0)
                set(i, 6, i and 1 == 0)
            }
            drawSquare(3, 3, 4)
            drawSquare(SIZE - 4, 3, 4)
            drawSquare(3, SIZE - 4, 4)
            drawSquare(ALIGNMENT, ALIGNMENT, 2)
        }

        private fun set(x: Int, y: Int, isDark: Boolean) {
            dark[y][x] = isDark
            taken[y][x] = true
        }

        /** The corner squares (4 around the centre, with their light edge) and the small one (2). */
        private fun drawSquare(centerX: Int, centerY: Int, reach: Int) {
            repeat(reach * 2 + 1) { row ->
                repeat(reach * 2 + 1) { column ->
                    val x = centerX + column - reach
                    val y = centerY + row - reach
                    if (x >= 0 && x < SIZE && y >= 0 && y < SIZE) {
                        val ring = Math.max(Math.abs(column - reach), Math.abs(row - reach))
                        set(x, y, if (reach == 2) ring != 1 else ring != 2 && ring != 4)
                    }
                }
            }
        }

        /** Which error correction and mask it has, twice, with check bits of its own. */
        fun drawFormat(mask: Int) {
            val data = (1 shl 3) or mask
            var rest = data
            repeat(10) { rest = (rest shl 1) xor ((rest shr 9) * 0x537) }
            val bits = ((data shl 10) or rest) xor 0x5412
            repeat(15) { i ->
                val isDark = (bits shr i) and 1 == 1
                when {
                    i < 6 -> set(8, i, isDark)
                    i < 8 -> set(8, i + 1, isDark)
                    i == 8 -> set(7, 8, isDark)
                    else -> set(14 - i, 8, isDark)
                }
                if (i < 8) set(SIZE - 1 - i, 8, isDark) else set(8, SIZE - 15 + i, isDark)
            }
            set(8, SIZE - 8, true)
        }

        /** Two columns at a time from the right, up and down in turn, past everything that's [taken]. */
        fun drawWords(words: IntArray, mask: Int) {
            var bit = 0
            var right = SIZE - 1
            var up = true
            while (right >= 1) {
                // The column with the dotted line is skipped.
                if (right == 6) right = 5
                repeat(SIZE) { step ->
                    val y = if (up) SIZE - 1 - step else step
                    repeat(2) { side ->
                        val x = right - side
                        if (!taken[y][x]) {
                            val isDark = bit < words.size * 8 && (words[bit shr 3] shr (7 - (bit and 7))) and 1 == 1
                            dark[y][x] = isDark xor flips(mask, x, y)
                            bit++
                        }
                    }
                }
                up = !up
                right -= 2
            }
        }
    }

    private fun flips(mask: Int, x: Int, y: Int): Boolean = when (mask) {
        0 -> (x + y) % 2 == 0
        1 -> y % 2 == 0
        2 -> x % 3 == 0
        3 -> (x + y) % 3 == 0
        4 -> (x / 3 + y / 2) % 2 == 0
        5 -> x * y % 2 + x * y % 3 == 0
        6 -> (x * y % 2 + x * y % 3) % 2 == 0
        else -> ((x + y) % 2 + x * y % 3) % 2 == 0
    }

    // region choosing the mask

    private fun penaltyOf(dark: Array<BooleanArray>): Int {
        var penalty = 0
        var darkCount = 0
        repeat(SIZE) { i ->
            penalty += linePenalty { dark[i][it] } + linePenalty { dark[it][i] }
            for (square in dark[i]) if (square) darkCount++
        }
        repeat(SIZE - 1) { y ->
            repeat(SIZE - 1) { x ->
                val color = dark[y][x]
                if (dark[y][x + 1] == color && dark[y + 1][x] == color && dark[y + 1][x + 1] == color) penalty += 3
            }
        }
        // 10 for each 5% it's away from half dark.
        val total = SIZE * SIZE
        return penalty + Math.abs(darkCount * 20 - total * 10) / total * 10
    }

    /** Long runs of one color, and what looks like a corner square (1011101 with four light ones next to it). */
    private inline fun linePenalty(at: (Int) -> Boolean): Int {
        var penalty = 0
        var run = 0
        var last = false
        var recent = 0
        repeat(SIZE) { i ->
            val square = at(i)
            if (i > 0 && square == last) run++ else run = 1
            last = square
            if (run == 5) penalty += 3 else if (run > 5) penalty++
            recent = ((recent shl 1) or (if (square) 1 else 0)) and 0x7FF
            if (i >= 10 && (recent == 0x5D0 || recent == 0x05D)) penalty += 40
        }
        return penalty
    }

    // endregion
}
