package com.github.yutaplug.fixes.plainsymbols

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlainSymbolsTest {
    @Test
    fun symbolsStayText() {
        for (found in arrayOf("\u2122", "\u2122\ufe0f", ":tm:")) assertEquals("\u2122", PlainSymbols.of(found))
        for (found in arrayOf("\u00a9", "\u00a9\ufe0f", ":copyright:")) assertEquals("\u00a9", PlainSymbols.of(found))
        for (found in arrayOf("\u00ae", "\u00ae\ufe0f", ":registered:")) assertEquals("\u00ae", PlainSymbols.of(found))
    }

    @Test
    fun otherEmojisStayEmojis() {
        for (found in arrayOf("\u2764\ufe0f", ":heart:", ":tm", "tm", "\ud83d\ude00")) assertNull(PlainSymbols.of(found))
    }
}
