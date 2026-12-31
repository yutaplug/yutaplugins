package com.github.yutaplug.fixes.replypreviews

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar

class HiddenRunTest {
    private val noon = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 30, 12, 0, 0) }.timeInMillis
    private val run = HiddenRun()

    @Test
    fun knowsARunByItsFirstMessage() {
        assertEquals(0L, run.next(1, noon, false))
        assertEquals(2L, run.next(2, noon + 1, true))
        assertEquals(2L, run.next(3, noon + 2, true))
    }

    @Test
    fun aShownMessageEndsTheRun() {
        assertEquals(1L, run.next(1, noon, true))
        assertEquals(0L, run.next(2, noon + 1, false))
        assertEquals(3L, run.next(3, noon + 2, true))
    }

    @Test
    fun aNewDayEndsTheRun() {
        assertEquals(1L, run.next(1, noon, true))
        assertEquals(2L, run.next(2, noon + 24 * 60 * 60 * 1000L, true))
    }
}
