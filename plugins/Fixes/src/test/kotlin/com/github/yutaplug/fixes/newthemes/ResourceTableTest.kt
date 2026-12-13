package com.github.yutaplug.fixes.newthemes

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class ResourceTableTest {
    private fun sample(sdkVersion: Int = 0, colors: Int = 0): ByteArray {
        val table = ResourceTable(0x7f, "com.aliucord", sdkVersion)
        table.nameType(6, "color")
        if (colors != 0) table.reserve(6, colors)
        table.nameType(0x1d, "style")
        table.put(0x7f060010, "primary_600", table.color(0xCC000000.toInt()))
        table.put(0x7f060003, "primary_dark_600", table.color(0xFF36373E.toInt()))
        table.putStyle(
            0x7f1d0400,
            "fixes_look",
            listOf(
                0x7f0401e2 to table.color(0xFF202024.toInt()),
                0x01010036 to table.color(0xFF000000.toInt()),
                0x7f040100 to table.string("dark"),
            ),
        )
        return table.toBytes()
    }

    @Test
    fun chunkSizesAddUp() {
        val bytes = sample()
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0x0002, buffer.getShort(0).toInt())
        assertEquals(bytes.size, buffer.getInt(4))
        // The value pool, then the package, fill the table exactly.
        val poolSize = buffer.getInt(12 + 4)
        val packageAt = 12 + poolSize
        assertEquals(0x0200, buffer.getShort(packageAt).toInt())
        assertEquals(bytes.size - packageAt, buffer.getInt(packageAt + 4))
        // Write it out for a manual `aapt2 dump resources` check when FIXES_TABLE_OUT is set.
        System.getenv("FIXES_TABLE_OUT")?.let { File(it).writeBytes(bytes) }
    }

    /** Every type chunk's configuration: its size, then the SDK version 24 bytes in, and nothing else. */
    @Test
    fun sdkVersionIsTheOnlyQualifier() {
        val bytes = sample(29, 0x500)
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var types = 0
        val counts = ArrayList<Int>()
        var at = 12 + buffer.getInt(12 + 4) // the package chunk
        val packageEnd = at + buffer.getInt(at + 4)
        at += buffer.getShort(at + 2).toInt() // past the package header
        while (at < packageEnd) {
            if (buffer.getShort(at).toInt() == 0x0202) counts.add(buffer.getInt(at + 12))
            if (buffer.getShort(at).toInt() == 0x0201) {
                val config = at + 20
                assertEquals(64, buffer.getInt(config))
                var i = 4
                while (i < 64) {
                    val expected = if (i == 24) 29 else 0
                    assertEquals("byte $i of the configuration", expected, buffer.get(config + i).toInt())
                    i++
                }
                types++
            }
            at += buffer.getInt(at + 4)
        }
        assertEquals(2, types)
        // The color type declares the reserved count; the style type its own.
        assertEquals(listOf(0x500, 0x401), counts)
        System.getenv("FIXES_LEGACY_TABLE_OUT")?.let { File(it).writeBytes(bytes) }
    }
}
