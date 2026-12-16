package com.github.yutaplug.fixes.profilestyles

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.IOException
import java.nio.ByteBuffer

class Woff2Test {
    /** A woff2 file with a `CFF ` table (number 13) and one with a tag of its own, stored without compressing. */
    private fun font(cffFlags: Int): ByteArray {
        val data = "outlines!".toByteArray() + "own".toByteArray()
        val directory = byteArrayOf(cffFlags.toByte(), 9, 0x3f) + "ABCD".toByteArray() + byteArrayOf(3)
        // Brotli, lowest bit first: 0 (64 KB window), 0 (not the last block), 00 (a 16-bit length), the length - 1,
        // 1 (stored), then the bytes and an empty last block.
        val bits = ((data.size - 1) shl 4) or (1 shl 20)
        val packed = byteArrayOf(bits.toByte(), (bits shr 8).toByte(), (bits shr 16).toByte()) + data + byteArrayOf(3)
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).apply {
            writeInt(0x774F4632)
            write("OTTO".toByteArray())
            writeInt(48 + directory.size + packed.size)
            writeShort(2)
            writeShort(0)
            writeInt(0)
            writeInt(packed.size)
            write(ByteArray(24))
            write(directory)
            write(packed)
        }
        return bytes.toByteArray()
    }

    @Test
    fun rebuildsThePlainFont() {
        val plain = Woff2.unpack(font(13))
        val read = ByteBuffer.wrap(plain)
        assertEquals("OTTO", String(plain, 0, 4))
        assertEquals(2, read.getShort(4).toInt())
        assertEquals("ABCD", String(plain, 12, 4))
        assertEquals("CFF ", String(plain, 28, 4))
        assertArrayEquals("own".toByteArray(), plain.copyOfRange(read.getInt(20), read.getInt(20) + read.getInt(24)))
        assertArrayEquals("outlines!".toByteArray(), plain.copyOfRange(read.getInt(36), read.getInt(36) + read.getInt(40)))
        assertEquals(0, plain.size % 4)
    }

    @Test
    fun refusesWhatItCannotRebuild() {
        assertThrows(IOException::class.java) { Woff2.unpack(font(13 or 0x40)) }
        assertThrows(IOException::class.java) { Woff2.unpack(ByteArray(100)) }
    }
}
