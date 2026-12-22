package com.github.yutaplug.fixes

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayOutputStream

class ProtoMessageTest {
    private fun bytes(hex: String): ByteArray {
        val pairs = hex.split(' ').filter { it.isNotEmpty() }
        return ByteArray(pairs.size) { Integer.parseInt(pairs[it], 16).toByte() }
    }

    private fun join(vararg parts: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        for (part in parts) out.write(part)
        return out.toByteArray()
    }

    @Test
    fun fixed64IsWrittenLittleEndianAfterItsKey() {
        // Key: field 1, wire type 1 (fixed64) = 0x09.
        assertArrayEquals(bytes("09 01 00 00 00 00 00 00 00"), ProtoMessage.fixed64(1, 1L))
        assertArrayEquals(bytes("21 08 07 06 05 04 03 02 01"), ProtoMessage.fixed64(4, 0x0102030405060708L))
    }

    @Test
    fun fixed64ReadsBackEveryValue() {
        val values = longArrayOf(0L, 1L, 1140967757647716374L, -1L, Long.MAX_VALUE, Long.MIN_VALUE)
        for (value in values) assertEquals(value, ProtoMessage.read(ProtoMessage.fixed64(1, value)).fixed64(1))
    }

    @Test
    fun repeatedFixed64ReadsPackedAndSingleOnes() {
        val ids = listOf(1140967757647716374L, 1L, -1L)
        assertArrayEquals(bytes("0A 08 08 07 06 05 04 03 02 01"), ProtoMessage.packedFixed64(1, listOf(0x0102030405060708L)))
        assertEquals(ids, ProtoMessage.read(ProtoMessage.packedFixed64(1, ids)).fixed64s(1))
        val mixed = join(ProtoMessage.packedFixed64(1, ids), ProtoMessage.fixed64(1, 5L))
        assertEquals(ids + 5L, ProtoMessage.read(mixed).fixed64s(1))
        assertEquals(0, ProtoMessage.packedFixed64(1, emptyList()).size)
    }

    /** A favorites section: two map entries (channel id → FavoriteChannel), then `muted`. */
    private fun favorites(): ByteArray {
        fun entry(id: Long, position: Long) = ProtoMessage.nested(
            1,
            join(ProtoMessage.fixed64(1, id), ProtoMessage.nested(2, join(ProtoMessage.varint(2, 1L), ProtoMessage.varint(3, position)))),
        )
        return join(entry(111L, 0L), entry(1140967757647716374L, 1L), ProtoMessage.varint(2, 1L))
    }

    @Test
    fun mapEntriesAreReadInOrderWithTheirValues() {
        val entries = ProtoMessage.read(favorites()).children(1)
        assertEquals(2, entries.size)
        assertEquals(111L, entries[0].fixed64(1))
        assertEquals(1140967757647716374L, entries[1].fixed64(1))
        assertEquals(1L, entries[1].child(2)?.number(2))
        assertEquals(1L, entries[1].child(2)?.number(3))
    }

    @Test
    fun replacingTheEntriesKeepsTheOtherFields() {
        val section = ProtoMessage.read(favorites())
        // Only the second entry kept, written back as it was read.
        val kept = ProtoMessage.nested(1, section.children(1)[1].toBytes())
        val updated = ProtoMessage.read(section.replacing(1, kept).toBytes())
        assertEquals(1, updated.children(1).size)
        assertEquals(1140967757647716374L, updated.children(1)[0].fixed64(1))
        assertEquals(1L, updated.number(2))
    }
}
