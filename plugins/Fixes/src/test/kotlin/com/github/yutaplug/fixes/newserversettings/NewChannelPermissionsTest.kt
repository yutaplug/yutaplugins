package com.github.yutaplug.fixes.newserversettings

import org.junit.Assert.assertEquals
import org.junit.Test

class NewChannelPermissionsTest {
    private val sendMessages = 1L shl 11
    private val polls = 1L shl 49
    private val official = 1L shl 53

    @Test
    fun `what the page doesn't show stays`() {
        assertEquals(sendMessages or official, keepUnknown(sendMessages, official, sendMessages or polls))
    }

    @Test
    fun `what was turned off on the page doesn't come back`() {
        assertEquals(0L, keepUnknown(0L, sendMessages or polls, sendMessages or polls))
    }

    @Test
    fun `nothing is added when the channel had nothing`() {
        assertEquals(polls, keepUnknown(polls, 0L, sendMessages))
    }
}
