package com.github.yutaplug.fixes.profileprivacy

import com.github.yutaplug.fixes.ProtoMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileSharingTest {
    private fun settings(vararg sections: ByteArray) =
        ProtoMessage.read(sections.fold(ByteArray(0)) { all, section -> all + section })

    @Test
    fun `never set means all servers and telling friends`() {
        val sharing = ProfileSharing.of(ProtoMessage.EMPTY)
        assertEquals(Audience.ALL_SERVERS, sharing.audience)
        assertEquals(true, sharing.tellFriends)
    }

    @Test
    fun `an empty wrapper means friends aren't told`() {
        val sharing = ProfileSharing.of(settings(ProtoMessage.nested(7, ProtoMessage.nested(24, ByteArray(0)))))
        assertEquals(false, sharing.tellFriends)
    }

    @Test
    fun `a change keeps the rest of its section and leaves out the others`() {
        val before = settings(
            ProtoMessage.nested(7, ProtoMessage.varint(7, 2)),
            ProtoMessage.nested(8, ProtoMessage.varint(25, 1) + ProtoMessage.varint(32, 3)),
        )
        val change = ProfileSharing(Audience.FRIENDS, null)
        val sent = ProtoMessage.read(change.changeTo(before))
        assertNull(sent.child(7))
        assertEquals(1L, sent.child(8)?.number(25))
        assertEquals(1L, sent.child(8)?.number(32))
        assertTrue(change.isIn(ProfileSharing.of(sent)))
        assertFalse(change.isIn(ProfileSharing.of(before)))
    }

    @Test
    fun `both settings go out together`() {
        val sent = ProtoMessage.read(ProfileSharing(Audience.SMALL_SERVERS, false).changeTo(ProtoMessage.EMPTY))
        val kept = ProfileSharing.of(sent)
        assertEquals(Audience.SMALL_SERVERS, kept.audience)
        assertEquals(false, kept.tellFriends)
    }
}
