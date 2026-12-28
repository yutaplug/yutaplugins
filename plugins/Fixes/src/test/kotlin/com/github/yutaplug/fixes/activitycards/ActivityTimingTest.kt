package com.github.yutaplug.fixes.activitycards

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ActivityTimingTest {
    private fun timing(start: Long, end: Long, created: Long, listening: Boolean = false, watching: Boolean = false) =
        ActivityTiming(start, end, created, listening, watching)

    @Test
    fun hoursGoOnAfterADay() {
        assertEquals("0:05", ActivityTiming.text(5_999))
        assertEquals("12:34", ActivityTiming.text(754_000))
        assertEquals("134:09:48", ActivityTiming.text((134 * 3600 + 9 * 60 + 48) * 1000L))
    }

    @Test
    fun countsFromCreationWithoutAStart() {
        val game = timing(0, 0, 10_000)
        assertTrue(game.hasTimer)
        assertEquals(5_000, game.timer(15_000))
        assertFalse(timing(0, 0, 0).hasTimer)
    }

    @Test
    fun countsDownToAnEndThatWasAhead() {
        val game = timing(10_000, 60_000, 12_000)
        assertTrue(game.countsDown(20_000))
        assertEquals(40_000, game.timer(20_000))
        // Past the end it counts up again.
        assertFalse(game.countsDown(70_000))
        assertEquals(60_000, game.timer(70_000))
    }

    @Test
    fun musicNeverCountsDown() {
        val song = timing(0, 60_000, 10_000, listening = true)
        assertTrue(song.hasTimer)
        assertFalse(song.countsDown(20_000))
        assertEquals(10_000, song.timer(20_000))
        assertEquals(50_000, song.timer(90_000))
    }

    @Test
    fun barNeedsAStartAndAnEnd() {
        val song = timing(10_000, 60_000, 10_000, listening = true)
        assertTrue(song.hasBar)
        assertFalse(song.hasTimer)
        assertEquals(50_000, song.length)
        assertEquals(50_000, song.progress(99_000))
        assertEquals(0, song.progress(5_000))
        assertTrue(timing(10_000, 60_000, 10_000, watching = true).hasBar)
        assertFalse(timing(10_000, 60_000, 10_000).hasBar)
        assertFalse(timing(10_000, 0, 10_000, listening = true).hasBar)
    }
}
