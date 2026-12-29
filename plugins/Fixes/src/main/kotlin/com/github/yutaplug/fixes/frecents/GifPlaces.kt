package com.github.yutaplug.fixes.frecents

/**
 * Where each GIF of a grid goes: always below the shortest column so far, so a GIF's place only depends on the ones
 * before it, never on how the list was scrolled. [heights] are the tiles' heights, with [gap] left below each.
 */
internal class GifPlaces(heights: IntArray, columns: Int, private val gap: Int) {
    val count = heights.size
    val columnOf = IntArray(count)
    val tops = IntArray(count)
    private val bottoms = IntArray(count)

    /** The lowest edge of all GIFs up to each one. Unlike [bottoms], it never goes back up. */
    private val lowest = IntArray(count)

    /** How tall the whole grid is. */
    val height: Int

    init {
        val ends = IntArray(columns)
        var deepest = 0
        var i = 0
        while (i < count) {
            var shortest = 0
            var c = 1
            while (c < columns) {
                if (ends[c] < ends[shortest]) shortest = c
                c++
            }
            columnOf[i] = shortest
            tops[i] = ends[shortest]
            bottoms[i] = tops[i] + heights[i]
            ends[shortest] = bottoms[i] + gap
            deepest = Math.max(deepest, ends[shortest])
            lowest[i] = if (i == 0) bottoms[i] else Math.max(lowest[i - 1], bottoms[i])
            i++
        }
        height = deepest
    }

    fun heightOf(position: Int) = bottoms[position] - tops[position]

    fun isBetween(position: Int, from: Int, to: Int) = bottoms[position] > from && tops[position] < to

    /** The first GIF that reaches below [line], or [count]. */
    fun firstBelow(line: Int) = firstOver(lowest, line)

    /** The first GIF that starts at [line] or lower, or [count]. Tops never go back up either. */
    fun firstFrom(line: Int) = firstOver(tops, line - 1)

    /** The first index in [sorted] with more than [line], or [count]. */
    private fun firstOver(sorted: IntArray, line: Int): Int {
        var low = 0
        var high = count
        while (low < high) {
            val middle = (low + high) ushr 1
            if (sorted[middle] > line) high = middle else low = middle + 1
        }
        return low
    }
}
