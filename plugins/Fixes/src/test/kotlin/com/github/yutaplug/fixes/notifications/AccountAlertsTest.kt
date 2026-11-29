package com.github.yutaplug.fixes.notifications

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountAlertsTest {
    private fun switch(title: String) = AccountSwitch.ALL.first { it.title.startsWith(title) }

    private val voice = switch("Voice Activity Notifications")
    private val online = switch("Friends Online")
    private val status = switch("Status Notifications")
    private val stream = switch("Get notifications when your friends stream")
    private val shareOnline = switch("Share when I come online")
    private val never = AccountSwitch.REACTIONS[2]

    /** Bytes from hex pairs separated by spaces. */
    private fun bytes(hex: String): ByteArray {
        val pairs = hex.split(' ').filter { it.isNotEmpty() }
        return ByteArray(pairs.size) { Integer.parseInt(pairs[it], 16).toByte() }
    }

    @Test
    fun nothingSetMeansDiscordsDefaults() {
        val states = AccountAlerts.states(ByteArray(0))
        for (switch in AccountSwitch.OTHERS + AccountSwitch.SHARING) assertTrue(switch.title, states.getValue(switch))
        assertTrue(states.getValue(AccountSwitch.REACTIONS[0]))
        assertFalse(states.getValue(AccountSwitch.REACTIONS[1]))
        assertFalse(states.getValue(never))
    }

    @Test
    fun readsBoolWrappersAndTheStatusEnum() {
        // notifications: voice BoolValue(false), online BoolValue(true), status 2 (off)
        val states = AccountAlerts.states(bytes("3a 0a 5a 02 08 00 62 02 08 01 48 02"))
        assertFalse(states.getValue(voice))
        assertTrue(states.getValue(online))
        assertFalse(states.getValue(status))
        // An empty BoolValue is false; a missing one is the default, true.
        assertFalse(AccountAlerts.states(bytes("3a 02 5a 00")).getValue(voice))
    }

    @Test
    fun changeSendsOnlyItsSectionWithTheOtherFieldsKept() {
        // versions: data_version 7; notifications: an unknown fixed64 field 3, voice true
        val settings = bytes("0a 02 18 07 3a 0d 19 01 02 03 04 05 06 07 08 5a 02 08 01")
        assertArrayEquals(bytes("3a 0d 19 01 02 03 04 05 06 07 08 5a 02 08 00"), AccountAlerts.change(settings, mapOf(voice to false)))
        assertEquals(7L, AccountAlerts.version(settings))
    }

    @Test
    fun changeWritesLongFieldNumbersPicksAndOtherSections() {
        val change = AccountAlerts.change(ByteArray(0), linkedMapOf(shareOnline to false, never to true, stream to false))
        // notifications: share online (25) BoolValue(false), reactions (7) 2; voice_and_video: stream (7) false
        assertArrayEquals(bytes("3a 07 ca 01 02 08 00 38 02 2a 04 3a 02 08 00"), change)
        val states = AccountAlerts.states(change)
        assertFalse(states.getValue(shareOnline))
        assertTrue(states.getValue(never))
        assertFalse(states.getValue(stream))
    }

    @Test
    fun aFieldThatWasThereTwiceIsWrittenOnce() {
        assertArrayEquals(bytes("3a 04 5a 02 08 00"), AccountAlerts.change(bytes("3a 08 5a 02 08 01 5a 02 08 01"), mapOf(voice to false)))
    }
}
