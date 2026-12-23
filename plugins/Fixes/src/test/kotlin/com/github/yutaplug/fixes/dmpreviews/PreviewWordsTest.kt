package com.github.yutaplug.fixes.dmpreviews

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewWordsTest {
    @Test
    fun oneLine() {
        assertEquals("a b c", PreviewWords.oneLine("  a\n\nb \t c\n"))
        assertEquals("", PreviewWords.oneLine(" \n "))
        val long = PreviewWords.oneLine("x".repeat(239) + "\uD83D\uDE00 and more")
        assertEquals("x".repeat(239), long)
    }

    @Test
    fun markup() {
        assertFalse(PreviewWords.hasMarkup("see you at 5, ok?"))
        for (text in listOf("**hi**", "<@123>", ":)", "https://a.b", "nice \uD83D\uDE00")) assertTrue(text, PreviewWords.hasMarkup(text))
        assertTrue(PreviewWords.isOnlyLink("https://tenor.com/view/x-1"))
        assertFalse(PreviewWords.isOnlyLink("look https://tenor.com/view/x-1"))
    }

    @Test
    fun files() {
        assertNull(PreviewWords.files(0, 0, 0))
        assertEquals("Sent an image", PreviewWords.files(1, 0, 0))
        assertEquals("Sent 2 videos", PreviewWords.files(0, 2, 0))
        assertEquals("Sent 3 files", PreviewWords.files(1, 1, 1))
    }

    @Test
    fun system() {
        assertNull(PreviewWords.system(0, "Ann", null, false))
        assertNull(PreviewWords.system(19, "Ann", "Bob", false))
        assertEquals("You started a call.", PreviewWords.system(3, "You", null, false))
        assertEquals("Ann added you to the group.", PreviewWords.system(1, "Ann", "you", false))
        assertEquals("Ann left the group.", PreviewWords.system(2, "Ann", "Ann", true))
        assertEquals("Ann removed Bob from the group.", PreviewWords.system(2, "Ann", "Bob", false))
    }

    /** Fixes makes every fix before it gives them their logger and patcher. */
    @Test
    fun madeWithoutPlugin() = assertEquals("Glance", DmPreviewsFix().id)
}
