package com.github.yutaplug.fixes.addfriend

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AddFriendTest {
    private fun usable(vararg invites: String): String? =
        FriendLink.usable(JSONArray(invites.joinToString(",", "[", "]")), 100L) { it.toLong() }

    @Test
    fun usernamesHaveNoTag() {
        for (typed in arrayOf("yutaplug", " @YutaPlug ", "yutaplug#0", "yutaplug#0000")) {
            val target = FriendTarget.of(typed)!!
            assertEquals("yutaplug", target.shown)
            val body = target.request("")
            assertTrue(body.has("discriminator") && body.isNull("discriminator"))
            assertFalse(body.has("note"))
        }
        assertNull(FriendTarget.of("  "))
        assertNull(FriendTarget.of("@"))
    }

    @Test
    fun oldTagsAreKept() {
        val body = FriendTarget.of("Some Name#0042")!!.request("hi")
        assertEquals("Some Name", body.getString("username"))
        assertEquals("0042", body.getString("discriminator"))
        assertEquals("hi", body.getString("note"))
    }

    @Test
    fun onlyPendingRequestsHaveNotes() {
        val notes = RequestNotes.parse(
            JSONArray(
                """[{"id":"1","type":3,"note":" hi "},{"id":"2","type":4,"note":null},{"id":"3","type":3},""" +
                    """{"id":"4","type":1,"note":"old"}]""",
            ),
        )
        assertEquals(mapOf(1L to "hi", 2L to "", 3L to ""), notes)
    }

    @Test
    fun usesTheLinkThatWorksLongest() {
        assertEquals(
            "b",
            usable(
                """{"code":"a","type":2,"max_uses":5,"uses":1,"expires_at":"200"}""",
                """{"code":"b","type":2,"max_uses":5,"uses":4,"expires_at":"300"}""",
            ),
        )
        assertEquals("c", usable("""{"code":"c","type":2,"expires_at":null}"""))
    }

    @Test
    fun skipsLinksThatNoLongerWork() {
        assertNull(usable())
        assertNull(usable("""{"code":"expired","type":2,"expires_at":"99"}"""))
        assertNull(usable("""{"code":"used","type":2,"max_uses":5,"uses":5,"expires_at":"200"}"""))
        assertNull(usable(JSONObject().put("code", "server").put("type", 0).put("expires_at", "200").toString()))
    }
}
