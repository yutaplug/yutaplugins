package com.github.yutaplug.fixes.christmas

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class ChristmasDayTest {
    private fun at(month: Int, day: Int, hour: Int, year: Int = 2026): Calendar =
        Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(year, month, day, hour, 0, 0)
        }

    @Test
    fun onlyOnDecember25() {
        val date = ChristmasFix.DECEMBER_25
        assertTrue(ChristmasFix.isChristmas(at(Calendar.DECEMBER, 25, 0), date))
        assertTrue(ChristmasFix.isChristmas(at(Calendar.DECEMBER, 25, 23), date))
        assertFalse(ChristmasFix.isChristmas(at(Calendar.DECEMBER, 24, 23), date))
        assertFalse(ChristmasFix.isChristmas(at(Calendar.DECEMBER, 26, 0), date))
        assertFalse(ChristmasFix.isChristmas(at(Calendar.NOVEMBER, 25, 12), date))
    }

    @Test
    fun onThePickedDay() {
        assertTrue(ChristmasFix.isChristmas(at(Calendar.DECEMBER, 24, 12), 1224))
        assertFalse(ChristmasFix.isChristmas(at(Calendar.DECEMBER, 25, 12), 1224))
        assertTrue(ChristmasFix.isChristmas(at(Calendar.JANUARY, 7, 12), 107))
        assertFalse(ChristmasFix.isChristmas(at(Calendar.DECEMBER, 25, 12), 107))
    }

    @Test
    fun february29IsThe28thInOtherYears() {
        assertTrue(ChristmasFix.isChristmas(at(Calendar.FEBRUARY, 28, 12), 229))
        assertFalse(ChristmasFix.isChristmas(at(Calendar.FEBRUARY, 28, 12, 2028), 229))
        assertTrue(ChristmasFix.isChristmas(at(Calendar.FEBRUARY, 29, 12, 2028), 229))
    }
}
