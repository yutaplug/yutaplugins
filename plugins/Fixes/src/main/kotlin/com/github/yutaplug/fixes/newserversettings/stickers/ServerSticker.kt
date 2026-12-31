package com.github.yutaplug.fixes.newserversettings.stickers

import org.json.JSONObject

/** One of a server's stickers. */
internal class ServerSticker(
    val id: Long,
    val name: String,
    val description: String,
    /** The related emoji: a custom one's id, or a normal one itself (older stickers can have its name). */
    val tags: String,
    val format: Int,
    /** False when the server lost the boosts for it. */
    val available: Boolean,
    /** Who uploaded it, as Discord sent them. */
    val author: JSONObject?,
) {
    val authorId: Long get() = author?.optString("id")?.toLongOrNull() ?: 0L

    companion object {
        const val LOTTIE = 3
        const val GIF = 4

        /** [author] is for the answers that leave the uploader out. */
        fun read(json: JSONObject, author: JSONObject? = null) = ServerSticker(
            json.optString("id").toLongOrNull() ?: 0L,
            text(json, "name"),
            text(json, "description"),
            text(json, "tags"),
            json.optInt("format_type"),
            json.optBoolean("available", true),
            json.optJSONObject("user") ?: author,
        )

        /** optString gives "null" for a null. */
        private fun text(json: JSONObject, name: String) = if (json.isNull(name)) "" else json.optString(name)
    }
}

/** Discord's rules for a server's stickers, from its web client. Unit tested. */
internal object StickerRules {
    const val SHORTEST = 2
    const val NAME_LENGTH = 30
    const val DESCRIPTION_LENGTH = 100
    const val MOST_BYTES = 512 * 1024

    /** Pictures that have to be made smaller fit into a square of this. */
    const val SIDE = 320

    /** The slots a boost level adds, and the boosts it needs. */
    class Level(val tier: Int, val slots: Int, val boosts: Int)

    val LEVELS = listOf(Level(0, 5, 0), Level(1, 10, 2), Level(2, 15, 7), Level(3, 30, 14))

    /** [stickers] over the levels' slots, in their order. What's over the last level's number is still in it. */
    fun <T> byLevel(stickers: List<T>): List<List<T>> {
        val levels = ArrayList<List<T>>()
        var from = 0
        for (level in LEVELS) {
            val end = if (level === LEVELS.last()) stickers.size else Math.min(stickers.size, from + level.slots)
            levels.add(stickers.subList(from, end))
            from = end
        }
        return levels
    }

    /** All slots of a server with this boost level. */
    fun slotsAt(tier: Int): Int {
        var slots = 0
        for (level in LEVELS) if (level.tier <= tier) slots += level.slots
        return slots
    }

    /** What Discord wouldn't take, or null. */
    fun problem(name: String, description: String, tags: String): String? = when {
        name.length < SHORTEST -> "The name needs at least $SHORTEST characters"
        tags.isEmpty() -> "Choose a related emoji"
        description.isNotEmpty() && description.length < SHORTEST -> "The description needs at least $SHORTEST characters, or none"
        else -> null
    }

    enum class FileKind { PNG, APNG, GIF, OTHER }

    /** Told from what's in the file, since a picker's names and types can be wrong. */
    fun kindOf(file: ByteArray): FileKind = when {
        startsWith(file, 0x47, 0x49, 0x46, 0x38) -> FileKind.GIF
        !startsWith(file, 0x89, 0x50, 0x4E, 0x47) -> FileKind.OTHER
        moves(file) -> FileKind.APNG
        else -> FileKind.PNG
    }

    private fun startsWith(file: ByteArray, vararg bytes: Int): Boolean {
        if (file.size < bytes.size) return false
        var i = 0
        while (i < bytes.size) {
            if (file[i].toInt() and 0xFF != bytes[i]) return false
            i++
        }
        return true
    }

    /** An animated PNG says so in a part of its own, before the picture. */
    private fun moves(png: ByteArray): Boolean {
        var at = 8L
        while (at + 8 <= png.size) {
            val start = at.toInt()
            when (String(png, start + 4, 4, Charsets.ISO_8859_1)) {
                "acTL" -> return true
                "IDAT" -> return false
            }
            var length = 0L
            var i = 0
            while (i < 4) length = (length shl 8) or (png[start + i++].toLong() and 0xFF)
            // Its length and name before, a checksum after.
            at += length + 12
        }
        return false
    }
}
