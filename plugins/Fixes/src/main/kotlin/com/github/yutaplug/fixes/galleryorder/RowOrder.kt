package com.github.yutaplug.fixes.galleryorder

import java.util.Arrays

/**
 * Where the rows of a list sorted by date (newest first) belong, when the ones at its top are only there because
 * their date is in milliseconds. [places] are those rows' right positions, going up, and [sources] their rows.
 */
internal class RowOrder private constructor(private val places: IntArray, private val sources: IntArray) {
    /** The list's row that belongs at [position]. */
    fun row(position: Int): Int {
        val found = Arrays.binarySearch(places, position)
        if (found >= 0) return sources[found]
        val movedBefore = -(found + 1)
        return sources.size + position - movedBefore
    }

    companion object {
        /** Seconds reach this in the year 5138; milliseconds did in 1973. */
        private const val TOO_LATE = 100_000_000_000L

        /** The right order of [count] rows, or null when it's right already. Only reads as many dates as needed. */
        fun of(count: Int, dateAt: (Int) -> Long): RowOrder? {
            val dates = ArrayList<Long>()
            // Not dates.indices: Discord's IntRange can't be gone over.
            val rows = ArrayList<Int>()
            while (dates.size < count) {
                val date = dateAt(dates.size)
                if (date < TOO_LATE) break
                rows.add(dates.size)
                dates.add(seconds(date))
            }
            if (dates.isEmpty()) return null

            val moved = dates.size
            rows.sortByDescending { dates[it] }
            val sources = rows.toIntArray()
            val places = IntArray(moved)
            var row = moved
            var index = 0
            while (index < moved) {
                val date = dates[sources[index]]
                while (row < count && dateAt(row) > date) row++
                places[index] = row - moved + index
                index++
            }
            return RowOrder(places, sources)
        }

        private fun seconds(date: Long): Long {
            var seconds = date
            while (seconds >= TOO_LATE) seconds /= 1000
            return seconds
        }
    }
}
