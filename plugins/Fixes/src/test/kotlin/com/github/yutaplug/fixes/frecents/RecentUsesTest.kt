package com.github.yutaplug.fixes.frecents

import com.github.yutaplug.fixes.ProtoMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class RecentUsesTest {
    private fun entry(key: String, vararg uses: Long): ProtoMessage {
        val item = ProtoMessage.varint(1, uses.size.toLong()) + ProtoMessage.packed(2, uses.toList())
        return ProtoMessage.read(ProtoMessage.text(1, key) + ProtoMessage.nested(2, item))
    }

    private fun keys(entries: List<ProtoMessage>) = entries.map { it.text(1) }

    @Test
    fun aListWithRoomStaysAsItIs() {
        val entries = listOf(entry("a", 1), entry("b", 2))
        assertSame(entries, RecentUses.newest(entries, 2))
    }

    @Test
    fun theLongestUnusedAreLeftOut() {
        // "often" was used the most but the longest ago; the last use is what counts.
        val entries = listOf(entry("often", 1, 2, 3, 4), entry("new", 90), entry("old", 5), entry("mid", 7, 50))
        assertEquals(listOf("new", "mid"), keys(RecentUses.newest(entries, 2)))
    }

    @Test
    fun itemsWithoutUsesGoFirst() {
        val empty = ProtoMessage.read(ProtoMessage.text(1, "empty"))
        assertEquals(listOf("a"), keys(RecentUses.newest(listOf(empty, entry("a", 1)), 1)))
    }

    @Test
    fun itemsUsedAtTheSameTimeStillFitTheLimit() {
        val entries = ArrayList<ProtoMessage>()
        var i = 0
        while (i < 150) entries.add(entry("e${i++}", 1000))
        assertEquals(99, RecentUses.newest(entries, 99).size)
    }
}
