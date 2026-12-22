package com.github.yutaplug.fixes.themeschedule

import java.util.Calendar

/** A part of every day, in minutes since midnight: from [start] up to [end], over midnight when that's earlier. */
internal class DayPeriod(val start: Int, val end: Int) {
    fun contains(minute: Int): Boolean =
        if (start <= end) minute >= start && minute < end else minute >= start || minute < end

    fun contains(time: Calendar): Boolean = contains(time.get(Calendar.HOUR_OF_DAY) * 60 + time.get(Calendar.MINUTE))

    /** How long after [now] the period next starts or ends. Goes by the calendar, so clock changes are counted in. */
    fun untilChange(now: Calendar): Long = Math.min(until(start, now), until(end, now))

    private fun until(minute: Int, now: Calendar): Long {
        val next = now.clone() as Calendar
        next.set(Calendar.HOUR_OF_DAY, minute / 60)
        next.set(Calendar.MINUTE, minute % 60)
        next.set(Calendar.SECOND, 0)
        next.set(Calendar.MILLISECOND, 0)
        if (next.timeInMillis <= now.timeInMillis) next.add(Calendar.DAY_OF_MONTH, 1)
        return next.timeInMillis - now.timeInMillis
    }
}
