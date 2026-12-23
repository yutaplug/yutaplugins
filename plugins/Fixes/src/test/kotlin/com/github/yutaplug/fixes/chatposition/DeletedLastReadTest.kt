package com.github.yutaplug.fixes.chatposition

import org.junit.Assert.assertEquals
import org.junit.Test

class DeletedLastReadTest {
    private fun standIn(read: Long, vararg ids: Long) = DeletedLastRead.standIn(ids.size, read) { ids[it] }

    @Test
    fun lastReadIsThere() = assertEquals(0L, standIn(20, 10, 20, 30))

    @Test
    fun lastReadWasDeleted() {
        assertEquals(10L, standIn(20, 5, 10, 30, 40))
        assertEquals(10L, standIn(20, 10, 30))
    }

    @Test
    fun leftAlone() {
        // Unread for longer than what's loaded, an older part of the chat, nothing loaded, never read.
        assertEquals(0L, standIn(20, 30, 40))
        assertEquals(0L, standIn(20, 5, 10))
        assertEquals(0L, standIn(20))
        assertEquals(0L, standIn(0, 10, 20))
    }
}
