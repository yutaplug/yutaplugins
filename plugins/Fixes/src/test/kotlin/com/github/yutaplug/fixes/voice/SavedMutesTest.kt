package com.github.yutaplug.fixes.voice

import com.github.yutaplug.fixes.ProtoMessage
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class SavedMutesTest {
    private fun bytes(vararg parts: ByteArray) = parts.fold(ByteArray(0)) { all, part -> all + part }

    private fun user(id: Long, vararg value: ByteArray) =
        ProtoMessage.nested(1, bytes(ProtoMessage.fixed64(1, id), ProtoMessage.nested(2, bytes(*value))))

    /** One muted at volume 50 with a soundboard field, one only with a volume, and a stream. */
    private val section = ProtoMessage.read(
        bytes(
            user(10, ProtoMessage.varint(1, 1), ProtoMessage.float(2, 50f), ProtoMessage.fixed64(3, 5), ProtoMessage.varint(4, 1)),
            user(20, ProtoMessage.float(2, 150f)),
            ProtoMessage.nested(2, bytes(ProtoMessage.fixed64(1, 30), ProtoMessage.nested(2, ProtoMessage.varint(1, 1)))),
        ),
    )

    @Test
    fun readsOnlyMutedUsers() = assertEquals(setOf(10L), SavedMutes.read(section))

    @Test
    fun changesMutesAndKeepsTheRest() {
        val changed = SavedMutes.with(section, mapOf(10L to false, 20L to true), 99)
        assertEquals(setOf(20L), SavedMutes.read(changed))
        val unmuted = changed.children(1)[0].child(2)!!
        assertEquals(99L, unmuted.fixed64(3))
        assertEquals(1L, unmuted.number(4))
        val expected = ProtoMessage.read(
            bytes(
                ProtoMessage.float(2, 50f),
                ProtoMessage.varint(4, 1),
                ProtoMessage.varint(1, 0),
                ProtoMessage.fixed64(3, 99),
            ),
        )
        assertArrayEquals(expected.toBytes(), unmuted.toBytes())
        assertArrayEquals(section.child(2)!!.toBytes(), changed.child(2)!!.toBytes())
    }

    @Test
    fun newEntriesHaveNormalVolume() {
        val changed = SavedMutes.with(ProtoMessage.EMPTY, mapOf(40L to true, 50L to false), 7)
        assertEquals(setOf(40L), SavedMutes.read(changed))
        assertEquals(1, changed.children(1).size)
        val value = changed.children(1)[0].child(2)!!
        // The volume comes first: field 2 as fixed32, 100f little-endian.
        assertArrayEquals(byteArrayOf(0x15, 0, 0, 0xC8.toByte(), 0x42), value.toBytes().copyOf(5))
    }

    @Test
    fun findsDifferences() = assertEquals(setOf(1L, 3L), SavedMutes.difference(setOf(1L, 2L), setOf(2L, 3L)))
}
