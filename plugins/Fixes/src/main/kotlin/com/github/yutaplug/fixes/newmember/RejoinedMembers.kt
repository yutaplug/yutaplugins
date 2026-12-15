package com.github.yutaplug.fixes.newmember

import com.aliucord.Logger
import com.discord.api.guildmember.GuildMember
import com.github.yutaplug.fixes.FixPatcher
import com.github.yutaplug.fixes.GsonFields
import com.github.yutaplug.fixes.parsedExtras
import com.google.gson.internal.bind.ReflectiveTypeAdapterFactory
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter

/**
 * Members who left their server and joined it again: bit 0 (DID_REJOIN) of a member's `flags`, which 126.21's member
 * class doesn't have. Gson's member reader is taught the field (see [GsonFields]).
 *
 * They're kept by the moment they joined, in milliseconds: members inside messages come without their user's id, but
 * every copy of a member carries its `joined_at`. Only the recent ones are kept, the only ones the badge asks about.
 */
internal class RejoinedMembers(logger: Logger) {
    private val joins = parsedExtras<Long, Boolean>(MAX_JOINS)

    /** A rejoined member whose `flags` came before its `joined_at`, read by the same thread right after. */
    private val waiting = ThreadLocal<GuildMember>()

    private val json = GsonFields(logger, { names -> names.containsAll(MEMBER_NAMES) }) { fields ->
        if (!fields.containsKey("flags")) {
            fields["flags"] = FlagsField()
            fields["joined_at"]?.let { fields["joined_at"] = JoinedField(it) }
        }
    }

    fun start(patcher: FixPatcher) = json.start(patcher)

    fun stop() {
        json.stop()
        joins.clear()
    }

    fun contains(joinedAt: Long) = joins.containsKey(joinedAt)

    private fun keep(joinedAt: Long) {
        if (System.currentTimeMillis() - joinedAt <= NewMemberBadgeFix.NEW_FOR_MS) joins[joinedAt] = true
    }

    /** Read only: nothing writes a member's flags back. */
    private inner class FlagsField : ReflectiveTypeAdapterFactory.a("flags", false, true) {
        override fun a(reader: JsonReader, value: Any) {
            // By name: the enum's fields are renamed in Discord's Gson.
            if (reader.N().name != "NUMBER") {
                reader.U()
                return
            }
            if (reader.y() and DID_REJOIN == 0) return
            val member = value as? GuildMember ?: return
            val joined = member.g()
            if (joined != null) keep(joined.g()) else waiting.set(member)
        }

        override fun b(writer: JsonWriter, value: Any) {}

        override fun c(value: Any) = false
    }

    /** Discord's own `joined_at`, which also finishes a member whose flags were read before it. */
    private inner class JoinedField(private val own: ReflectiveTypeAdapterFactory.a) :
        ReflectiveTypeAdapterFactory.a("joined_at", true, true) {
        override fun a(reader: JsonReader, value: Any) {
            own.a(reader, value)
            val rejoined = waiting.get() ?: return
            waiting.remove()
            if (rejoined === value) rejoined.g()?.let { keep(it.g()) }
        }

        override fun b(writer: JsonWriter, value: Any) = own.b(writer, value)

        override fun c(value: Any) = own.c(value)
    }

    private companion object {
        const val DID_REJOIN = 1
        const val MAX_JOINS = 2000
        val MEMBER_NAMES = setOf("joined_at", "premium_since", "communication_disabled_until", "roles", "nick")
    }
}
