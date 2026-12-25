package com.github.yutaplug.fixes.serversettings

import com.github.yutaplug.fixes.serversettings.CommandRules.CHANNEL
import com.github.yutaplug.fixes.serversettings.CommandRules.ROLE
import com.github.yutaplug.fixes.serversettings.CommandRules.USER
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandRulesTest {
    private val server = 1000L
    private val me = 7L
    private val mods = 20L
    private val muted = 21L
    private val manageMessages = 1L shl 13

    private fun map(vararg overrides: CommandOverride) = overrides.associateBy { it.key }

    private fun canUse(
        app: Map<String, CommandOverride> = emptyMap(),
        command: Map<String, CommandOverride>? = null,
        defaults: Long? = null,
        permissions: Long = 0L,
    ) = CommandRules.canUse(server, me, listOf(mods, muted), permissions, app, command, defaults)

    @Test
    fun everyoneCanByDefault() {
        assertTrue(canUse())
        assertTrue(canUse(command = emptyMap()))
    }

    @Test
    fun theMostSpecificOverrideWins() {
        val everyoneOff = CommandOverride(server, ROLE, false)
        assertFalse(canUse(app = map(everyoneOff)))
        assertTrue(canUse(app = map(everyoneOff, CommandOverride(mods, ROLE, true))))
        // One role that allows is enough.
        assertTrue(canUse(app = map(CommandOverride(muted, ROLE, false), CommandOverride(mods, ROLE, true))))
        assertFalse(canUse(app = map(CommandOverride(muted, ROLE, false))))
        assertFalse(canUse(app = map(CommandOverride(mods, ROLE, true), CommandOverride(me, USER, false))))
    }

    @Test
    fun aCommandsOwnOverridesComeFirst() {
        val appOff = map(CommandOverride(server, ROLE, false))
        assertTrue(canUse(app = appOff, command = map(CommandOverride(mods, ROLE, true))))
        // One for someone else leaves the app's in place.
        assertFalse(canUse(app = appOff, command = map(CommandOverride(99, ROLE, true))))
    }

    @Test
    fun whatTheAppAsksFor() {
        assertFalse(canUse(defaults = manageMessages))
        assertTrue(canUse(defaults = manageMessages, permissions = manageMessages))
        assertFalse(canUse(defaults = 0L, permissions = manageMessages))
        assertTrue(canUse(defaults = 0L, permissions = 8L))
        // The app's overrides don't replace what it asks for, a command's own do.
        assertFalse(canUse(app = map(CommandOverride(mods, ROLE, true)), defaults = manageMessages))
        assertTrue(canUse(command = map(CommandOverride(mods, ROLE, true)), defaults = manageMessages))
    }

    @Test
    fun administratorsAlwaysCan() {
        assertTrue(canUse(app = map(CommandOverride(me, USER, false)), permissions = 8L))
    }

    @Test
    fun theAppsStandardOnesAreOnlySentWhenTheyDeny() {
        val shown = CommandRules.ofApp(server, map(CommandOverride(mods, ROLE, true)))
        assertEquals(setOf("20:1", "1000:1", "999:3"), shown.keys)
        assertEquals(listOf("20:1"), CommandRules.toSaveForApp(server, shown.values).map { it.key })
        val off = CommandRules.ofApp(server, map(CommandOverride(999, CHANNEL, false)))
        assertEquals(listOf("999:3"), CommandRules.toSaveForApp(server, off.values).map { it.key })
    }

    @Test
    fun comparing() {
        val one = listOf(CommandOverride(1, ROLE, true), CommandOverride(1, USER, false))
        assertTrue(CommandRules.same(one, listOf(CommandOverride(1, USER, false), CommandOverride(1, ROLE, true))))
        assertFalse(CommandRules.same(one, listOf(CommandOverride(1, USER, true), CommandOverride(1, ROLE, true))))
        assertFalse(CommandRules.same(one, listOf(CommandOverride(1, ROLE, true))))
    }

    @Test
    fun names() {
        assertEquals(listOf("Administrator"), CommandRules.permissionNames(0L))
        assertEquals(listOf("Manage Messages", "Timeout Members"), CommandRules.permissionNames(manageMessages or (1L shl 40)))
        assertEquals(listOf("Pin Messages"), CommandRules.permissionNames(1L shl 51))
        assertEquals(listOf("Manage Official Messages"), CommandRules.permissionNames(1L shl 53))
    }
}
