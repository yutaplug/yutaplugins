package com.github.yutaplug.fixes.linkparens

/**
 * Where a bare link really ends, like newer Discord: punctuation at its end (a sentence's period, a quote) isn't part
 * of it, and neither is a ")" it didn't open, so "(see https://example.com)" leaves the ")" out while
 * "https://en.wikipedia.org/wiki/The_Hobbit_(film_series)" keeps it. Shared by sent messages (Links with parentheses)
 * and the chat box's highlighting (Markdown while typing), so both agree on where a link stops.
 */
internal object LinkEnds {
    private const val TRAILING = ".,:;\"']"

    /** The end of the link in source[start, end), which runs to the first space or "<". */
    fun end(source: CharSequence, start: Int, end: Int): Int {
        var opened = 0
        var closed = 0
        var i = start
        while (i < end) {
            when (source[i]) {
                '(' -> opened++
                ')' -> closed++
            }
            i++
        }
        var last = end
        while (last > start) {
            val c = source[last - 1]
            if (TRAILING.indexOf(c) >= 0) {
                last--
            } else if (c == ')' && closed > opened) {
                closed--
                last--
            } else {
                break
            }
        }
        return last
    }
}
