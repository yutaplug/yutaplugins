package com.github.yutaplug.fixes.christmas

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class ChristmasDayTest {
    private fun at(month: Int, day: Int, hour: Int): Calendar =
        Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(2026, month, day, hour, 0, 0)
        }

    @Test
    fun onlyOnDecember25() {
        assertTrue(ChristmasFix.isChristmas(at(Calendar.DECEMBER, 25, 0)))
        assertTrue(ChristmasFix.isChristmas(at(Calendar.DECEMBER, 25, 23)))
        assertFalse(ChristmasFix.isChristmas(at(Calendar.DECEMBER, 24, 23)))
        assertFalse(ChristmasFix.isChristmas(at(Calendar.DECEMBER, 26, 0)))
        assertFalse(ChristmasFix.isChristmas(at(Calendar.NOVEMBER, 25, 12)))
    }
}
