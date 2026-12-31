package com.github.yutaplug.fixes.callsounds

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ActivityChangeTest {
    private val me = 1L

    private fun inCall(before: Map<String, Set<Long>>, after: Map<String, Set<Long>>) = ActivityChange.inCall(before, after, me)

    @Test
    fun everyoneInTheCallHearsAnActivityStart() {
        assertEquals(CallSound.ACTIVITY_START, inCall(emptyMap(), mapOf("a" to setOf(2L))))
        assertEquals(CallSound.ACTIVITY_START, inCall(emptyMap(), mapOf("a" to setOf(me))))
    }

    @Test
    fun othersActivitiesAreOtherwiseSilent() {
        assertNull(inCall(mapOf("a" to setOf(2L)), mapOf("a" to setOf(2L, 3L))))
        assertNull(inCall(mapOf("a" to setOf(2L, 3L)), mapOf("a" to setOf(2L))))
        assertNull(inCall(mapOf("a" to setOf(2L)), emptyMap()))
    }

    @Test
    fun joiningAndLeavingYourActivity() {
        assertEquals(CallSound.ACTIVITY_JOIN, inCall(mapOf("a" to setOf(2L)), mapOf("a" to setOf(2L, me))))
        assertEquals(CallSound.ACTIVITY_JOIN, inCall(mapOf("a" to setOf(me)), mapOf("a" to setOf(me, 2L))))
        assertEquals(CallSound.ACTIVITY_LEAVE, inCall(mapOf("a" to setOf(me, 2L)), mapOf("a" to setOf(me))))
        assertEquals(CallSound.ACTIVITY_END, inCall(mapOf("a" to setOf(me, 2L)), mapOf("a" to setOf(2L))))
        assertEquals(CallSound.ACTIVITY_END, inCall(mapOf("a" to setOf(me)), emptyMap()))
    }

    @Test
    fun theSamePeopleMakeNoSound() {
        assertNull(inCall(mapOf("a" to setOf(me, 2L)), mapOf("a" to setOf(me, 2L))))
        assertNull(ActivityChange.inChat(setOf(me), setOf(me)))
        assertNull(ActivityChange.inChat(null, null))
    }

    @Test
    fun yourActivityInAChat() {
        assertEquals(CallSound.ACTIVITY_START, ActivityChange.inChat(null, setOf(me, 2L)))
        assertEquals(CallSound.ACTIVITY_JOIN, ActivityChange.inChat(setOf(me), setOf(me, 2L)))
        assertEquals(CallSound.ACTIVITY_LEAVE, ActivityChange.inChat(setOf(me, 2L), setOf(me)))
        assertEquals(CallSound.ACTIVITY_END, ActivityChange.inChat(setOf(me), null))
    }
}
