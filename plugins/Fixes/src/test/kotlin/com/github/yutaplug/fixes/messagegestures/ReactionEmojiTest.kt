package com.github.yutaplug.fixes.messagegestures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReactionEmojiTest {
    @Test
    fun unicodeEmojisAreTheirCharacters() {
        val emoji = ReactionEmoji.parse("\uD83D\uDC4D")
        assertEquals("\uD83D\uDC4D", emoji.key)
        assertNull(emoji.id)
    }

    @Test
    fun customEmojisHaveTheirIdAsKey() {
        val still = ReactionEmoji.parse("<:blob_wave:123456789012345678>")
        assertEquals("blob_wave", still.name)
        assertEquals("123456789012345678", still.key)
        assertFalse(still.animated)
        assertTrue(ReactionEmoji.parse("<a:party:42>").animated)
    }

    @Test
    fun brokenValuesAreTheHeart() {
        for (saved in listOf("", "<>", "<:name>", "<:name:abc>", "<::1>")) {
            assertEquals(ReactionEmoji.DEFAULT, ReactionEmoji.parse(saved).key)
        }
    }
}
