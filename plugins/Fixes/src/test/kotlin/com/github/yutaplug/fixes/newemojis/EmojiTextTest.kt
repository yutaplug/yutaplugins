package com.github.yutaplug.fixes.newemojis

import org.junit.Assert.assertEquals
import org.junit.Test

class EmojiTextTest {
    /** What's taken as plain text from the start of [message]. */
    private fun text(message: String): String {
        val matcher = EmojiText.PATTERN.matcher(message)
        return if (matcher.find()) matcher.group() else ""
    }

    @Test
    fun endsBeforeJoinedEmojis() {
        assertEquals("hi ", text("hi \u2764\uFE0F\u200D\uD83E\uDE79"))
        assertEquals("hi ", text("hi \u2764\uFE0F\u200D\uD83D\uDD25 there"))
        assertEquals("a", text("a\u26D3\uFE0F\u200D\uD83D\uDCA5"))
    }

    @Test
    fun endsBeforeSkinTones() {
        assertEquals("hi ", text("hi \u270C\uD83C\uDFFD"))
        assertEquals("hi ", text("hi \u26F9\uD83C\uDFFB\u200D\u2642\uFE0F"))
    }

    @Test
    fun keepsEverythingElse() {
        assertEquals("hi \u2764\uFE0F you", text("hi \u2764\uFE0F you"))
        assertEquals("hi ", text("hi \uD83E\uDE79"))
        assertEquals("one", text("one\ntwo"))
        assertEquals("see ", text("see https://a.b"))
        assertEquals("h\u00E9llo \u4F60\u597D", text("h\u00E9llo \u4F60\u597D"))
    }
}
