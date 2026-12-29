package com.github.yutaplug.fixes.fakenitro

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HiddenColorsTest {
    private val colors = intArrayOf(0x00FF12, 0xABCDEF)

    private fun hidden(text: String) = StringBuilder().apply { for (c in text) appendCodePoint(0xE0000 + c.code) }.toString()

    @Test
    fun `colors are written like Vencord does`() {
        assertEquals("hi " + hidden("[#00ff12,#abcdef]"), HiddenColors.write("hi", colors))
        assertEquals(hidden("[#00ff12,#abcdef]"), HiddenColors.write("", colors))
    }

    @Test
    fun `written colors are read`() {
        assertArrayEquals(colors, HiddenColors.read(HiddenColors.write("some bio \uD83D\uDE00", colors)))
        assertArrayEquals(intArrayOf(0x1, 0xFFF), HiddenColors.read(hidden("[#1,#FFF]") + " text after"))
    }

    @Test
    fun `bios without colors have none`() {
        assertNull(HiddenColors.read(null))
        assertNull(HiddenColors.read("[#00ff12,#abcdef]"))
        assertNull(HiddenColors.read(hidden("gbeng")))
    }

    @Test
    fun `new colors replace the old ones and nothing else`() {
        val flag = "\uD83C\uDFF4" + hidden("gbeng") + String(Character.toChars(0xE007F))
        val bio = "line one\nEngland $flag"
        val once = HiddenColors.write(bio, intArrayOf(1, 2))
        assertArrayEquals(intArrayOf(1, 2), HiddenColors.read(once))
        assertEquals(HiddenColors.write(bio, colors), HiddenColors.write(once, colors))
        assertEquals(bio, HiddenColors.write(once, null))
        assertEquals(bio, HiddenColors.write(bio, null))
    }
}
