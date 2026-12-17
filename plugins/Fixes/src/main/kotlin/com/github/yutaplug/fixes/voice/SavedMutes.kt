package com.github.yutaplug.fixes.voice

import com.github.yutaplug.fixes.ProtoMessage
import java.io.ByteArrayOutputStream

/**
 * Reads and changes who's muted in the `audio_context_settings` section of an account's settings: a map (field 1) from
 * a user's id to their `muted` (1), `volume` (2, a float, 100 is normal), `modified_at` (3) and soundboard fields.
 * Everything else in it (volumes, streams, fields added later) stays as it was written.
 */
internal object SavedMutes {
    private const val USERS = 1
    private const val ID = 1
    private const val VALUE = 2
    private const val MUTED = 1
    private const val VOLUME = 2
    private const val MODIFIED_AT = 3

    /** The ids of the muted people in [section]. */
    fun read(section: ProtoMessage): Set<Long> {
        val muted = HashSet<Long>()
        for (entry in section.children(USERS)) {
            val id = entry.fixed64(ID) ?: continue
            if (entry.child(VALUE)?.number(MUTED) == 1L) muted.add(id) else muted.remove(id)
        }
        return muted
    }

    /** [section] with the [changes] (muted or not, by user id), as made at [now] in milliseconds. */
    fun with(section: ProtoMessage, changes: Map<Long, Boolean>, now: Long): ProtoMessage {
        val users = ByteArrayOutputStream()
        val left = LinkedHashMap(changes)
        for (entry in section.children(USERS)) {
            val id = entry.fixed64(ID)
            val muted = if (id == null) null else left.remove(id)
            val kept = if (id == null || muted == null) entry else entryOf(id, entry.child(VALUE) ?: ProtoMessage.EMPTY, muted, now)
            users.write(ProtoMessage.nested(USERS, kept.toBytes()))
        }
        for ((id, muted) in left) {
            // Nobody there to unmute.
            if (!muted) continue
            // Without a volume it would read as 0, so they'd stay silent on other devices once unmuted.
            val normal = ProtoMessage.read(ProtoMessage.float(VOLUME, 100f))
            users.write(ProtoMessage.nested(USERS, entryOf(id, normal, true, now).toBytes()))
        }
        return section.replacing(USERS, users.toByteArray())
    }

    private fun entryOf(id: Long, value: ProtoMessage, muted: Boolean, now: Long): ProtoMessage {
        val changed = value
            .replacing(MUTED, ProtoMessage.varint(MUTED, if (muted) 1L else 0L))
            .replacing(MODIFIED_AT, ProtoMessage.fixed64(MODIFIED_AT, now))
        return ProtoMessage.EMPTY
            .replacing(ID, ProtoMessage.fixed64(ID, id))
            .replacing(VALUE, ProtoMessage.nested(VALUE, changed.toBytes()))
    }

    /** Who's in only one of the two. */
    fun difference(a: Set<Long>, b: Set<Long>): Set<Long> {
        val out = HashSet<Long>()
        for (id in a) if (id !in b) out.add(id)
        for (id in b) if (id !in a) out.add(id)
        return out
    }
}
