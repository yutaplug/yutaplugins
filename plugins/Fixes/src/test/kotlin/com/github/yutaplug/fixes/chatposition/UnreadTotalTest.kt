package com.github.yutaplug.fixes.chatposition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UnreadTotalTest {
    private val total = UnreadTotal(100)

    /** Loads the messages with these ids. */
    private fun load(ids: LongRange, hasNewest: Boolean) {
        val list = ArrayList<Long>()
        var id = ids.first
        while (id <= ids.last) list.add(id++)
        total.onLoaded(list.size, hasNewest) { list[it] }
    }

    @Test
    fun countsLoadedMessages() {
        load(91L..140L, true)
        assertEquals(40, total.count)
        assertTrue(total.isKnown)
        load(91L..141L, true)
        assertEquals(41, total.count)
    }

    @Test
    fun staysWhenOnlyOldMessagesAreLoaded() {
        load(91L..140L, true)
        load(10L..60L, false)
        assertTrue(total.isAway)
        assertEquals(40, total.count)
    }

    @Test
    fun staysWhenOnlySomeNewMessagesAreLoaded() {
        load(91L..140L, true)
        load(60L..107L, false)
        assertEquals(40, total.count)
    }

    @Test
    fun followsTheChannelMeanwhile() {
        load(91L..140L, true)
        load(10L..60L, false)
        total.onSent(141)
        total.onSent(142)
        assertEquals(42, total.count)
        total.onDeleted(120)
        // Already read.
        total.onDeleted(50)
        assertEquals(41, total.count)
    }

    @Test
    fun countsAgainBackAtTheNewest() {
        load(91L..140L, true)
        load(10L..60L, false)
        // Discord already says so, but the old messages are still loaded.
        load(10L..60L, true)
        assertEquals(40, total.count)
        load(93L..142L, true)
        assertFalse(total.isAway)
        assertEquals(42, total.count)
    }

    @Test
    fun keepsTheNumberWhileNothingIsLoaded() {
        load(91L..140L, true)
        load(LongRange.EMPTY, false)
        assertEquals(40, total.count)
    }

    @Test
    fun saysAtLeastWhenTheNewestWereNeverLoaded() {
        load(10L..60L, false)
        assertFalse(total.isKnown)
        assertEquals(1, total.count)
        load(60L..107L, false)
        assertEquals(7, total.count)
    }
}
