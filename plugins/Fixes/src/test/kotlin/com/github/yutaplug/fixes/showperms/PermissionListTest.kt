package com.github.yutaplug.fixes.showperms

import com.github.yutaplug.fixes.showperms.PermissionList.Change
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionListTest {
    private val sendMessages = 1L shl 11
    private val attachFiles = 1L shl 15
    private val bypassSlowmode = 1L shl 52
    private val officialMessages = 1L shl 53

    @Test
    fun eachPermissionOnce() {
        val bits = PermissionList.all.map { it.bit }
        assertEquals(bits.size, bits.toSet().size)
        // All of docs.discord.food's, without Clyde AI's (47), which is gone.
        val expected = HashSet<Int>()
        var bit = 0
        while (bit <= 53) expected.add(bit++)
        expected.remove(47)
        assertEquals(expected, bits.toSet())
    }

    @Test
    fun adminsHaveTheNewerOnes() {
        val all = PermissionList.complete(PermissionList.ADMINISTRATOR)
        assertTrue(all and bypassSlowmode != 0L)
        assertEquals(0L, all and officialMessages)
        assertEquals(sendMessages, PermissionList.complete(sendMessages))
    }

    @Test
    fun rolesChangesWinOverEveryones() {
        val denied = Change(0L, sendMessages)
        val allowed = Change(sendMessages, 0L)
        assertEquals(0L, PermissionList.ofRole(sendMessages, 0L, denied, Change.NONE))
        assertEquals(sendMessages, PermissionList.ofRole(sendMessages, 0L, denied, allowed))
        assertEquals(attachFiles, PermissionList.ofRole(sendMessages, attachFiles, allowed, denied))
    }

    @Test
    fun channelsCantChangeAdmins() {
        val given = PermissionList.ofRole(0L, PermissionList.ADMINISTRATOR, Change(0L, sendMessages), Change(0L, sendMessages))
        assertTrue(given and sendMessages != 0L)
    }

    @Test
    fun strongestComeFirst() {
        val given = PermissionList.strongestFirst(sendMessages or bypassSlowmode or (1L shl 2) or PermissionList.VIEW_CHANNEL)
        assertEquals(listOf(2, 10, 11, 52), given.map { it.bit })
    }
}
