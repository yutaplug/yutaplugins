package com.github.yutaplug.fixes.embedplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SkipTapsTest {
    private val taps = SkipTaps()

    private fun tap(side: Int, at: Long) = taps.tap(side, 10_000 + at, 300)

    @Test
    fun doubleTapThenMore() {
        assertFalse(tap(1, 0))
        assertTrue(tap(1, 200))
        // Slower than a double tap, but going on with it.
        assertTrue(tap(1, 800))
        assertEquals(2, taps.skips)
        // After a pause it starts over.
        assertFalse(tap(1, 1600))
        assertEquals(0, taps.skips)
        assertTrue(tap(1, 1800))
        assertEquals(1, taps.skips)
    }

    @Test
    fun singleTaps() {
        assertFalse(tap(-1, 0))
        assertFalse(tap(-1, 400))
        assertFalse(tap(1, 500))
        assertTrue(tap(1, 600))
        assertFalse(tap(-1, 700))
    }

    @Test
    fun sides() {
        assertEquals(-1, SkipTaps.sideAt(10f, 100))
        assertEquals(0, SkipTaps.sideAt(50f, 100))
        assertEquals(1, SkipTaps.sideAt(90f, 100))
        assertEquals(0, SkipTaps.sideAt(-1f, 100))
        assertEquals(0, SkipTaps.sideAt(10f, 0))
    }
}
