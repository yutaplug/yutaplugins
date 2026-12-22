package com.github.yutaplug.fixes.themeschedule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class DayPeriodTest {
    private fun at(hour: Int, minute: Int): Calendar = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
        clear()
        set(2026, Calendar.DECEMBER, 31, hour, minute, 0)
    }

    @Test
    fun withinOneDay() {
        val period = DayPeriod(0, 7 * 60)
        assertTrue(period.contains(at(0, 0)))
        assertTrue(period.contains(at(6, 59)))
        assertFalse(period.contains(at(7, 0)))
        assertFalse(period.contains(at(23, 59)))
    }

    @Test
    fun overMidnight() {
        val period = DayPeriod(22 * 60 + 30, 6 * 60)
        assertFalse(period.contains(at(22, 29)))
        assertTrue(period.contains(at(22, 30)))
        assertTrue(period.contains(at(0, 0)))
        assertTrue(period.contains(at(5, 59)))
        assertFalse(period.contains(at(6, 0)))
    }

    @Test
    fun nextChange() {
        val period = DayPeriod(22 * 60, 6 * 60)
        val hour = 60 * 60_000L
        assertEquals(hour, period.untilChange(at(21, 0)))
        // At a change itself, the next one counts, also over New Year.
        assertEquals(8 * hour, period.untilChange(at(22, 0)))
        assertEquals(7 * hour, period.untilChange(at(23, 0)))
        assertEquals(16 * hour, period.untilChange(at(6, 0)))
    }
}
