package com.github.yutaplug.fixes.newthemes

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class ResourceTableTest {
    private fun sample(): ByteArray {
        val table = ResourceTable(0x7f, "com.aliucord")
        table.nameType(6, "color")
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
}
