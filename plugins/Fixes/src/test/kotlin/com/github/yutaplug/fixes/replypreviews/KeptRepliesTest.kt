package com.github.yutaplug.fixes.replypreviews

import org.junit.Assert.assertEquals
import org.junit.Test

class KeptRepliesTest {
    private fun replied(vararg ids: Long) = LinkedHashMap<Long, String>().apply { for (id in ids) put(id, "loaded") }

    @Test
    fun dropsTheOldestThatNoLoadedReplyNeeds() {
        val replied = replied(1, 2, 3, 4, 5)
        KeptReplies.dropOldest(replied, setOf(1L, 3L), 3)
        assertEquals(listOf(1L, 3L, 5L), ArrayList(replied.keys))
    }

    @Test
    fun neverDropsNeededOnes() {
        val replied = replied(1, 2, 3)
        KeptReplies.dropOldest(replied, setOf(1L, 3L), 1)
        assertEquals(listOf(1L, 3L), ArrayList(replied.keys))
    }

    @Test
    fun dropsNothingWithRoomLeft() {
        val replied = replied(1, 2)
        KeptReplies.dropOldest(replied, emptySet(), 5)
        assertEquals(2, replied.size)
    }

    @Test
    fun forgetsTheChannelsOfDroppedOnes() {
        val channels = hashMapOf(10L to setOf(1L, 2L), 20L to setOf(3L), 30L to setOf(4L, 5L))
        KeptReplies.forgetDropped(channels, setOf(1L, 4L), setOf(5L))
        assertEquals(mapOf(10L to setOf(1L), 30L to setOf(4L, 5L)), channels)
    }
}
