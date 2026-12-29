package com.github.yutaplug.fixes.fakenitro

import com.discord.api.permission.Permission
import com.discord.api.premium.PremiumTier
import com.discord.models.domain.emoji.ModelEmojiCustom
import com.discord.stores.StoreEmoji
import com.discord.stores.StoreStream
import com.discord.utilities.permissions.PermissionUtils
import com.discord.widgets.chat.MessageManager
import java.lang.reflect.Method

/** What you may use in a channel, and where messages are sent. */
internal object Sending {
    /** The one every message goes through: text, mentions, files, channel (null for the open one), stickers, ... */
    val send: Method get() = MessageManager::class.java.declaredMethods.first { it.name == "sendMessage" && it.parameterTypes.size == 9 }

    fun tier(): PremiumTier? = StoreStream.getUsers().me.premiumTier

    /** Any Nitro: animated emojis and other servers' ones. */
    fun hasNitro(): Boolean {
        val tier = tier()
        return tier != null && tier != PremiumTier.NONE && tier != PremiumTier.PREMIUM_GUILD_SUBSCRIPTION_ONLY
    }

    /** The server [channelId] is in, or 0 for a DM. */
    fun serverOf(channelId: Long): Long = StoreStream.getChannels().getChannel(channelId)?.i() ?: 0L

    /** Whether [permission] is given in a channel of [server]; always in DMs. */
    fun may(permission: Long, server: Long, channelId: Long): Boolean =
        server == 0L || PermissionUtils.can(permission, StoreStream.getPermissions().permissionsByChannel[channelId])

    fun mayUseOtherEmojis(server: Long, channelId: Long) = may(Permission.USE_EXTERNAL_EMOJIS, server, channelId)

    /** The emoji with this id, or null when it's of a server you're not in. */
    fun emoji(id: Long): ModelEmojiCustom? {
        for (server in StoreEmoji.`access$getCustomEmojiStore$p`(StoreStream.getEmojis()).allGuildEmoji.values) server[id]?.let { return it }
        return null
    }
}
