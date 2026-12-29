package com.github.yutaplug.fixes.embedplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptionsTest {
    @Test
    fun webVtt() {
        val captions = Captions.read(
            "WEBVTT\r\nKind: captions\r\nLanguage: en\r\n\r\n00:00:01.500 --> 00:00:03.000 align:start position:0%\r\n" +
                "<c>It&#39;s</c><00:00:02.000> here\r\nsecond line\r\n\r\n1\r\n01:00:00.000 --> 01:00:01.000\r\nLate\r\n",
        )
        assertNull(captions.at(0))
        assertNull(captions.at(1499))
        assertEquals("It's here\nsecond line", captions.at(1500))
        assertEquals("It's here\nsecond line", captions.at(2999))
        assertNull(captions.at(3000))
        assertEquals("Late", captions.at(3_600_500))
    }

    @Test
    fun youTubeXml() {
        val captions = Captions.read(
            "<?xml version=\"1.0\" encoding=\"utf-8\" ?><timedtext format=\"3\"><body>" +
                "<p t=\"100\" d=\"200\">One &amp; two</p>\n<p t=\"400\" d=\"100\"><s>a</s><s t=\"5\"> b</s></p></body></timedtext>",
        )
        assertEquals("One & two", captions.at(150))
        assertEquals("a b", captions.at(450))
    }

    @Test
    fun nothingToRead() {
        assertTrue(Captions.read("").isEmpty)
        assertNull(Captions.read("WEBVTT\n\n").at(5))
    }
}
