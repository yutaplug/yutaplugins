package com.github.yutaplug.fixes.messagegestures

/**
 * The emoji a double tap reacts with, saved in the settings the way messages hold it: a unicode emoji's characters, or
 * `<:name:id>` (`<a:name:id>` when animated) for a server's emoji.
 */
internal class ReactionEmoji private constructor(
    val name: String,
    /** The custom emoji's id; null for a unicode emoji. */
    val id: Long?,
    val animated: Boolean,
) {
    /** What Discord's reaction maps use as the key: the id, or the characters. */
    val key: String get() = id?.toString() ?: name

    companion object {
        /** Newer Discord's default, the red heart. */
        const val DEFAULT = "\u2764\uFE0F"

        fun parse(saved: String): ReactionEmoji {
            if (saved.isEmpty()) return ReactionEmoji(DEFAULT, null, false)
            if (!saved.startsWith("<") || !saved.endsWith(">")) return ReactionEmoji(saved, null, false)
            val parts = saved.substring(1, saved.length - 1).split(":")
            val id = if (parts.size == 3) parts[2].toLongOrNull() else null
            if (id == null || parts[1].isEmpty()) return ReactionEmoji(DEFAULT, null, false)
            return ReactionEmoji(parts[1], id, parts[0] == "a")
        }
    }
}
