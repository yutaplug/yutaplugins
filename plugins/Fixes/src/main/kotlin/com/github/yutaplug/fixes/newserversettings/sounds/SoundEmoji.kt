package com.github.yutaplug.fixes.newserversettings.sounds

import com.discord.models.domain.emoji.Emoji
import com.discord.models.domain.emoji.ModelEmojiCustom
import com.discord.stores.StoreEmoji
import com.discord.stores.StoreStream
import com.discord.utilities.images.MGImages
import com.facebook.drawee.view.SimpleDraweeView

/** A sound's emoji: a custom one by its id, or a normal one itself. */
internal object SoundEmoji {
    /** The emoji, or null when there's none or it isn't loaded. */
    fun find(guildId: Long, id: Long, emoji: String): Emoji? {
        val emojis = StoreStream.getEmojis()
        if (id != 0L) return StoreEmoji.`access$getCustomEmojiStore$p`(emojis).allGuildEmoji[guildId]?.get(id)
        return if (emoji.isEmpty()) null else emojis.unicodeEmojiSurrogateMap[emoji]
    }

    /** Shows it in [view], [size] pixels big. False when there's nothing to show. */
    fun show(view: SimpleDraweeView, guildId: Long, id: Long, emoji: String, size: Int): Boolean {
        val found = find(guildId, id, emoji)
        val link = when {
            found != null -> found.getImageUri(false, size, view.context)
            // Its picture only needs the id, also when it's another server's.
            id != 0L -> ModelEmojiCustom.getImageUri(id, false, size)
            else -> return false
        }
        MGImages.setImage(view, link)
        return true
    }
}
