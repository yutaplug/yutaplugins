package com.github.yutaplug.fixes.profileprivacy

import com.github.yutaplug.fixes.ProtoMessage
import java.io.ByteArrayOutputStream

/** Who sees your whole profile (`ProfileVisibility` in the settings protobuf). Everyone else sees a limited version. */
internal enum class Audience(val value: Long, val title: String, val description: String) {
    ALL_SERVERS(3, "Friends & All Servers", "Your full profile is visible to friends and any server you join."),
    SMALL_SERVERS(
        2,
        "Friends & Small Servers Only",
        "Your full profile is visible to friends and any server you join with 200 or fewer members. Everyone else sees " +
            "a limited version.",
    ),
    FRIENDS(1, "Friends Only", "Your full profile is visible to friends. Everyone else sees a limited version."),
}

/** The two profile privacy settings. In a change, null is one that stays as it is. */
internal class ProfileSharing(val audience: Audience?, val tellFriends: Boolean?) {
    val isEmpty get() = audience == null && tellFriends == null

    /** The change to send: the sections it's in, each whole, since Discord replaces each section it's sent. */
    fun changeTo(settings: ProtoMessage): ByteArray {
        val out = ByteArrayOutputStream()
        if (tellFriends != null) {
            val section = settings.child(NOTIFICATIONS) ?: ProtoMessage.EMPTY
            val changed = section.replacing(ON_PROFILE_UPDATE, ProtoMessage.boolWrapper(ON_PROFILE_UPDATE, tellFriends))
            out.write(ProtoMessage.nested(NOTIFICATIONS, changed.toBytes()))
        }
        if (audience != null) {
            val section = settings.child(PRIVACY) ?: ProtoMessage.EMPTY
            val changed = section.replacing(VISIBILITY, ProtoMessage.varint(VISIBILITY, audience.value))
            out.write(ProtoMessage.nested(PRIVACY, changed.toBytes()))
        }
        return out.toByteArray()
    }

    /** Whether [kept], what Discord has after saving this change, has everything in it. */
    fun isIn(kept: ProfileSharing) =
        (audience == null || audience == kept.audience) && (tellFriends == null || tellFriends == kept.tellFriends)

    companion object {
        private const val NOTIFICATIONS = 7
        private const val ON_PROFILE_UPDATE = 24
        private const val PRIVACY = 8
        private const val VISIBILITY = 32

        /** What an account has. Never set means all servers, and that friends are told, as in the web client. */
        fun of(settings: ProtoMessage): ProfileSharing {
            val visibility = settings.child(PRIVACY)?.number(VISIBILITY)
            val told = settings.child(NOTIFICATIONS)?.child(ON_PROFILE_UPDATE)
            return ProfileSharing(
                Audience.values().firstOrNull { it.value == visibility } ?: Audience.ALL_SERVERS,
                told == null || told.number(1) == 1L,
            )
        }
    }
}
