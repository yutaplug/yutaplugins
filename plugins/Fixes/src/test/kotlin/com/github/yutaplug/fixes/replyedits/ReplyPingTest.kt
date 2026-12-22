package com.github.yutaplug.fixes.replyedits

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplyPingTest {
    @Test
    fun off() {
        assertFalse(ReplyPing.isOn("hi", emptyList()))
        assertFalse(ReplyPing.isOn("hi", null))
        assertFalse(ReplyPing.isOn("hi <@12> and <@!34>", listOf(12L, 34L)))
    }

    @Test
    fun on() {
        assertTrue(ReplyPing.isOn("hi", listOf(12L)))
        assertTrue(ReplyPing.isOn(null, listOf(12L)))
        assertTrue(ReplyPing.isOn("hi <@12>", listOf(12L, 34L)))
        assertTrue(ReplyPing.isOn("hi <@123>", listOf(12L)))
    }
}
