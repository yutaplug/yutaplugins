package com.github.yutaplug.fixes.slowmodequeue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WaitingMessagesTest {
    private val queue = WaitingMessages()

    private fun message(text: String, channel: Long = CHANNEL, account: Long = ME) =
        WaitingMessage(account, channel, text, emptyList(), null)

    @Test
    fun sendsInOrderAfterTheSlowmode() {
        queue.add(message("one"), 10_000)
        queue.add(message("two"), 10_000)
        assertEquals(10_000 + WaitingMessages.MARGIN_MS, queue.sendsAt(CHANNEL))
        assertEquals("one", queue.take(ME, CHANNEL)?.text)
        queue.sent(CHANNEL, 70_000)
        assertEquals(70_000 + WaitingMessages.MARGIN_MS, queue.sendsAt(CHANNEL))
        assertEquals("two", queue.take(ME, CHANNEL)?.text)
        assertNull(queue.take(ME, CHANNEL))
        assertTrue(queue.isEmpty)
    }

    @Test
    fun oneThatCameTooEarlyStaysFirst() {
        queue.add(message("one"), 0)
        queue.add(message("two"), 0)
        queue.putBack(queue.take(ME, CHANNEL)!!, 5_000)
        assertEquals("one", queue.take(ME, CHANNEL)?.text)
    }

    @Test
    fun anotherAccountsMessagesAreLeftAlone() {
        queue.add(message("theirs", account = 9), 0)
        assertTrue(queue.waitingChannels(ME).isEmpty())
        assertNull(queue.take(ME, CHANNEL))
        assertEquals(0, queue.count(ME, CHANNEL))
        assertFalse(queue.isEmpty)
    }

    @Test
    fun lateMessagesWaitUntilReleased() {
        queue.add(message("one"), 10_000)
        val late = 10_000 + WaitingMessages.MARGIN_MS + WaitingMessages.LATE_MS + 1
        assertFalse(queue.isLate(CHANNEL, late - 1))
        assertTrue(queue.isLate(CHANNEL, late))
        queue.hold(CHANNEL)
        assertTrue(queue.waitingChannels(ME).isEmpty())
        queue.release(CHANNEL, late)
        assertFalse(queue.isLate(CHANNEL, late))
        assertEquals(setOf(CHANNEL), queue.waitingChannels(ME))
    }

    @Test
    fun cancelingTheLastOneForgetsTheChannel() {
        val only = message("one")
        queue.add(only, 10_000)
        queue.hold(CHANNEL)
        queue.remove(only)
        assertFalse(queue.isHeld(CHANNEL))
        queue.add(message("later"), 500)
        assertEquals(500 + WaitingMessages.MARGIN_MS, queue.sendsAt(CHANNEL))
    }

    private companion object {
        const val ME = 1L
        const val CHANNEL = 2L
    }
}
