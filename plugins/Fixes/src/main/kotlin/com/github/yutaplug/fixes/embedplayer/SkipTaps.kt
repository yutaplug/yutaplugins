package com.github.yutaplug.fixes.embedplayer

/**
 * Tells double taps on a side of the video from single ones. After a double tap, each further tap on that side skips
 * again, until there's a pause.
 */
internal class SkipTaps {
    private var side = 0
    private var last = 0L

    /** How many times it skipped in a row. */
    var skips = 0
        private set

    /** Whether a tap on [side] (-1 is left, 1 is right) at [now] skips. Two taps within [timeout] are a double tap. */
    fun tap(side: Int, now: Long, timeout: Long): Boolean {
        val again = side == this.side && now - last <= (if (skips > 0) MORE_MS else timeout)
        this.side = side
        last = now
        if (again) skips++ else skips = 0
        return again
    }

    companion object {
        /** How long after a skip one more tap still skips. */
        const val MORE_MS = 700L

        /** The side at [x] of a video [width] wide, or 0 for the middle. */
        fun sideAt(x: Float, width: Int): Int = when {
            x < 0f || width == 0 -> 0
            x < width * 0.38f -> -1
            x > width * 0.62f -> 1
            else -> 0
        }
    }
}
