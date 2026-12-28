package com.github.yutaplug.fixes.activitycards

/**
 * When an activity started and ends, and what newer Discord shows for it. The rules are its web app's: an activity
 * without a start counts from when it was made, and one whose end was still ahead then counts down to it, except music.
 * Times are in milliseconds, 0 when there's none.
 */
internal class ActivityTiming(sentStart: Long, private val end: Long, created: Long, listening: Boolean, watching: Boolean) {
    private val start = if (sentStart > 0) sentStart else created
    private val hasCountdown = end > 0 && created > 0 && end > created && !listening

    /** Music and videos that say where they start and end have a progress bar instead of the timer. */
    val hasBar = (listening || watching) && sentStart > 0 && end > sentStart

    val hasTimer = !hasBar && start > 0

    val length get() = end - start

    fun countsDown(now: Long): Boolean = hasCountdown && end > now

    /** What the timer shows: the time left while counting down, otherwise the time since the start. */
    fun timer(now: Long): Long = when {
        countsDown(now) -> end - now
        end <= 0 || hasCountdown -> Math.max(0L, now - start)
        else -> Math.max(0L, Math.min(now, end) - start)
    }

    /** How far the bar is. */
    fun progress(now: Long): Long = Math.max(0L, Math.min(now - start, length))

    companion object {
        /** 0:05, 12:34 or 134:09:48: hours go on after a day. */
        fun text(millis: Long): String {
            val seconds = millis / 1000
            val hours = seconds / 3600
            val minutes = seconds / 60 % 60
            val rest = two(seconds % 60)
            return if (hours > 0) "$hours:${two(minutes)}:$rest" else "$minutes:$rest"
        }

        private fun two(value: Long): String = if (value < 10) "0$value" else value.toString()
    }
}
