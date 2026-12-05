package com.github.yutaplug.fixes.frecents

import com.discord.models.domain.emoji.ModelEmojiUnicode
import com.discord.stores.StoreStream

/**
 * Between 126.21's emoji ids and the frecency settings' keys. 126.21 knows a custom emoji by its id and a unicode one by
 * its characters; the settings use the id or the unicode emoji's name ("skull_crossbones"). Skin tones are written
 * the way 126.21 names them ("thumbsup_tone2"); "thumbsup::skin-tone-2" is read too.
 */
internal object EmojiKeys {
    fun isSnowflake(text: String): Boolean {
        if (text.isEmpty()) return false
        var i = 0
        while (i < text.length) {
            val c = text[i++]
            if (c < '0' || c > '9') return false
        }
        return true
    }

    /** The settings key for 126.21's [uniqueId], or null for an emoji it doesn't know. */
    fun keyOf(uniqueId: String): String? {
        if (isSnowflake(uniqueId)) return uniqueId
        val emojis = StoreStream.getEmojis()
        val unicode = emojis.unicodeEmojiSurrogateMap[uniqueId] ?: emojis.unicodeEmojisNamesMap[uniqueId] ?: return null
        return unicode.firstName
    }

    /** 126.21's id for the settings' [key], or null for a unicode emoji this version doesn't have. */
    fun uniqueIdOf(key: String): String? {
        if (isSnowflake(key)) return key
        val emojis = StoreStream.getEmojis()
        val names = emojis.unicodeEmojisNamesMap
        var unicode: ModelEmojiUnicode? = names[key]
        if (unicode == null) {
            val tone = key.indexOf(SKIN_TONE)
            if (tone > 0) unicode = names[key.substring(0, tone) + "_tone" + key.substring(tone + SKIN_TONE.length)]
        }
        if (unicode == null) unicode = emojis.unicodeEmojiSurrogateMap[key]
        return unicode?.uniqueId
    }

    private const val SKIN_TONE = "::skin-tone-"
}
