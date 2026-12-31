package com.github.yutaplug.fixes.downloadnames

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaExtensionTest {
    @Test
    fun knowsNamesThatHaveOne() {
        assertTrue(MediaExtension.isIn("cat.PNG"))
        assertFalse(MediaExtension.isIn("Fixes 1.2.62"))
        assertFalse(MediaExtension.isIn("png"))
    }

    @Test
    fun readsLinks() {
        assertEquals("png", MediaExtension.ofLink("https://a.b/c/cat.png?width=5", "cat.png"))
        assertEquals("jpg", MediaExtension.ofLink("https://a.b/cat.jpg:large", "cat.jpg:large"))
        assertEquals("jpg", MediaExtension.ofLink("https://a.b/bafk@jpeg", "bafk@jpeg"))
        val proxied = "https://images-ext-1.discordapp.net/external/hash/?format=jpg&name=large/https/pbs.twimg.com/media/GD8"
        assertEquals("jpg", MediaExtension.ofLink(proxied, "GD8"))
        assertEquals("webp", MediaExtension.ofLink("$proxied?width=5&format=webp", "GD8"))
        assertNull(MediaExtension.ofLink("https://a.b/1/Aliucord", "Aliucord"))
        assertNull(MediaExtension.ofLink("https://a.b/page.php", "page.php"))
        assertNull(MediaExtension.ofLink("https://a.b", null))
    }

    @Test
    fun readsTypes() {
        assertEquals("jpg", MediaExtension.ofType("image/jpeg"))
        assertEquals("png", MediaExtension.ofType("image/PNG; charset=x"))
        assertEquals("mov", MediaExtension.ofType("video/quicktime"))
        assertNull(MediaExtension.ofType("text/html"))
        assertNull(MediaExtension.ofType("application/octet-stream"))
        assertNull(MediaExtension.ofType(null))
    }
}
