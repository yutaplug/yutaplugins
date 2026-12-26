package com.github.yutaplug.fixes.chatposition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UnreadTallyTest {
    private val tally = UnreadTally(10)

    @Test
    fun addsUpPages() {
        assertEquals(10L, tally.newestPaged)
        tally.addPage(100, 200, false)
        assertFalse(tally.isComplete)
        assertEquals(100, tally.count)
        assertEquals(200L, tally.newestPaged)
        tally.addPage(30, 300, true)
        assertTrue(tally.isComplete)
        assertEquals(130, tally.count)
    }

    @Test
    fun countsMessagesSentMeanwhileOnce() {
        tally.addPage(100, 200, false)
        tally.onSent(250)
        tally.onSent(400)
        // Not known yet whether something is missing before them.
        assertEquals(100, tally.count)
        tally.addPage(30, 300, true)
        assertEquals(131, tally.count)
        tally.onSent(300)
        tally.onSent(401)
        tally.onSent(401)
        assertEquals(132, tally.count)
    }

    @Test
    fun leavesOutDeletedMessages() {
        tally.addPage(100, 200, false)
        tally.onDeleted(150)
        // Read already, and not in a page yet.
        tally.onDeleted(5)
        tally.onDeleted(250)
        assertEquals(99, tally.count)
        tally.addPage(10, 300, true)
        tally.onSent(400)
        tally.onDeleted(400)
        assertEquals(109, tally.count)
    }

    @Test
    fun emptyLastPage() {
        tally.addPage(100, 200, false)
        tally.addPage(0, 200, true)
        assertEquals(100, tally.count)
        assertEquals(200L, tally.newestPaged)
    }
}
