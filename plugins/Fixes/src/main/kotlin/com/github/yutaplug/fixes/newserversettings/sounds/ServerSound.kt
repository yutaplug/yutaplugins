package com.github.yutaplug.fixes.newserversettings.sounds

import org.json.JSONObject

/** One of a server's soundboard sounds. */
internal class ServerSound(
    val id: Long,
    val name: String,
    /** From 0 to 100, though Discord has it from 0 to 1. */
    val volume: Int,
    /** Its custom emoji, or 0. */
    val emojiId: Long,
    /** Its normal emoji itself, or empty. */
    val emoji: String,
    /** False when the server lost the boosts for it. */
    val available: Boolean,
    /** Who uploaded it, as Discord sent them. */
    val author: JSONObject?,
) {
    val authorId: Long get() = author?.optString("id")?.toLongOrNull() ?: 0L

    companion object {
        /** [author] is for the answers that leave the uploader out. */
        fun read(json: JSONObject, author: JSONObject? = null): ServerSound {
            val emojiId = text(json, "emoji_id").toLongOrNull() ?: 0L
            return ServerSound(
                text(json, "sound_id").toLongOrNull() ?: 0L,
                text(json, "name"),
                Math.max(0, Math.min(100, Math.round(json.optDouble("volume", 1.0) * 100).toInt())),
                emojiId,
                if (emojiId == 0L) text(json, "emoji_name") else "",
                json.optBoolean("available", true),
                json.optJSONObject("user") ?: author,
            )
        }

        /** optString gives "null" for a null. */
        private fun text(json: JSONObject, name: String) = if (json.isNull(name)) "" else json.optString(name)
    }
}

/** Discord's rules for a server's sounds, from its docs and web client. Unit tested. */
internal object SoundRules {
    const val SHORTEST_NAME = 2
    const val LONGEST_NAME = 32
    const val MOST_BYTES = 512 * 1024

    /** Discord takes sounds up to this long. */
    const val LONGEST_MS = 5200

    /** The web client cuts sounds to this, so an encoder's few extra milliseconds never make one too long. */
    const val LONGEST_CUT_MS = 5000

    /** The formats Discord takes, by what they're called in an upload. */
    enum class Kind(val mime: String?) { MP3("audio/mpeg"), OGG("audio/ogg"), OTHER(null) }

    /** Told from what's in the file, since a picker's names and types can be wrong. */
    fun kindOf(file: ByteArray): Kind {
        if (startsWith(file, 'O', 'g', 'g', 'S')) return Kind.OGG
        if (startsWith(file, 'I', 'D', '3')) return Kind.MP3
        if (file.size < 2) return Kind.OTHER
        // Eleven set bits start each part of an MP3. AAC files start like that too, but have no layer.
        val second = file[1].toInt()
        val isPart = file[0].toInt() and 0xFF == 0xFF && second and 0xE0 == 0xE0
        return if (isPart && second and 0x06 != 0) Kind.MP3 else Kind.OTHER
    }

    private fun startsWith(file: ByteArray, vararg letters: Char): Boolean {
        if (file.size < letters.size) return false
        var i = 0
        while (i < letters.size) {
            if (file[i].toInt() != letters[i].code) return false
            i++
        }
        return true
    }

    /** How many sounds a server can have. [guild] is the server as Discord sends it. */
    fun slotsOf(guild: JSONObject): Int {
        val perks = guild.optJSONObject("premium_features")
        val byBoosts = if (perks != null && perks.has("additional_sound_slots")) {
            FREE_SLOTS + perks.optInt("additional_sound_slots")
        } else {
            when (guild.optInt("premium_tier")) {
                0 -> FREE_SLOTS
                1 -> 24
                2 -> 36
                else -> 48
            }
        }
        val features = guild.optJSONArray("features")
        var i = 0
        while (features != null && i < features.length()) {
            if (features.optString(i++) == "MORE_SOUNDBOARD") return Math.max(byBoosts, MORE_SLOTS)
        }
        return byBoosts
    }

    /** A picked file's name as a sound's, without its extension. */
    fun nameOf(file: String): String {
        val dot = file.lastIndexOf('.')
        val name = (if (dot > 0) file.substring(0, dot) else file).trim()
        return if (name.length > LONGEST_NAME) name.substring(0, LONGEST_NAME).trim() else name
    }

    private const val FREE_SLOTS = 8

    /** The web client's number. docs.discord.food still has 96. */
    private const val MORE_SLOTS = 200
}
