package com.github.yutaplug.fixes.messagegestures

import android.content.Context
import com.aliucord.Logger
import com.aliucord.Utils
import com.discord.api.channel.ChannelUtils
import com.discord.api.message.reaction.MessageReaction
import com.discord.api.message.reaction.MessageReactionEmoji
import com.discord.api.permission.Permission
import com.discord.api.premium.PremiumTier
import com.discord.models.domain.emoji.Emoji
import com.discord.models.domain.emoji.ModelEmojiCustom
import com.discord.models.message.Message
import com.discord.models.user.MeUser
import com.discord.stores.StoreEmojiCustom
import com.discord.stores.StoreStream
import com.discord.utilities.images.MGImages
import com.discord.utilities.permissions.PermissionUtils
import com.discord.widgets.chat.input.emoji.EmojiPickerContextType
import com.discord.widgets.chat.input.emoji.EmojiPickerListener
import com.discord.widgets.chat.input.emoji.EmojiPickerNavigator
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterEventsHandler
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.channellist.ChannelListParts

/** Reacting to a message without its menu or the emoji picker, for Tap tap. */
internal object QuickReactions {
    private val logger = Logger("Fixes/QuickReactions")

    /** How many different emojis Discord allows on one message. */
    private const val MAX_REACTIONS = 20

    /** Asked of Discord's CDN for the emoji shown in the options. */
    private const val IMAGE_SIZE = 96

    /** The message as it is now: the tapped row may still hold it as it was before the last reaction. */
    private fun current(message: Message): Message =
        StoreStream.getMessages().getMessage(message.channelId, message.id) ?: message

    /**
     * Whether a double tap can add or remove [emoji] on [message]. As in Discord, one that's already there only needs
     * the thread to be open, a new one the Add Reactions permission too.
     */
    fun canReact(message: Message, emoji: ReactionEmoji): Boolean = try {
        val channel = StoreStream.getChannels().getChannel(message.channelId)
        when {
            message.isLocal || message.isFailed || message.isEphemeralMessage || channel == null -> false
            channel.B()?.b() == true -> false
            current(message).reactionsMap.containsKey(emoji.key) -> true
            ChannelUtils.B(channel) -> !ChannelUtils.E(channel)
            else -> PermissionUtils.can(
                Permission.ADD_REACTIONS,
                StoreStream.getPermissions().permissionsByChannel[message.channelId],
            )
        }
    } catch (e: Throwable) {
        logger.error("Couldn't check whether a message can be reacted to", e)
        false
    }

    /**
     * Adds [emoji] to [message], or takes it off when you had already reacted with it, by doing what a tap on that
     * reaction under the message does: it shows at once, and is undone when Discord refuses it.
     */
    fun toggle(handler: WidgetChatListAdapterEventsHandler, message: Message, emoji: ReactionEmoji) {
        try {
            val channel = StoreStream.getChannels().getChannel(message.channelId) ?: return
            val reactions = current(message).reactionsMap
            val existing = reactions[emoji.key]
            if (existing == null) {
                val problem = when {
                    reactions.size >= MAX_REACTIONS -> "This message already has the most reactions it can have"
                    else -> problemWith(emoji, channel.i(), message.channelId)
                }
                if (problem != null) {
                    Utils.showToast(problem)
                    return
                }
            }
            val reaction = existing
                ?: MessageReaction(0, MessageReactionEmoji(emoji.id?.toString(), emoji.name, emoji.animated), false)
            val me = StoreStream.getUsers().me.id
            handler.onReactionClicked(channel.i(), me, message.channelId, message.id, reaction, true)
        } catch (e: Throwable) {
            logger.error("Couldn't react to a message", e)
        }
    }

    /** Why a server's emoji can't be used in this channel, by the emoji picker's own rules, or null when it can. */
    private fun problemWith(emoji: ReactionEmoji, guildId: Long, channelId: Long): String? {
        val id = emoji.id ?: return null
        var home = 0L
        var custom: ModelEmojiCustom? = null
        for ((server, emojis) in customEmojis().allGuildEmoji) {
            custom = emojis[id] ?: continue
            home = server
            break
        }
        if (custom == null || !custom.isAvailable) return ":${emoji.name}: isn't available to you anymore, pick another emoji in Tap tap's options"
        val external = home != guildId
        if (external && guildId != 0L &&
            !PermissionUtils.can(Permission.USE_EXTERNAL_EMOJIS, StoreStream.getPermissions().permissionsByChannel[channelId])
        ) {
            return "Emojis from other servers aren't allowed here"
        }
        if (!hasNitro() && (custom.isAnimated || (external && !custom.isManaged))) {
            return if (custom.isAnimated) "Animated emojis need Nitro" else "Using :${emoji.name}: outside its server needs Nitro"
        }
        return null
    }

    /** There's no static getter for this store, only the companion's. */
    private fun customEmojis(): StoreEmojiCustom {
        val companion = StoreStream::class.java.getDeclaredField("Companion").apply { isAccessible = true }.get(null)!!
        return companion.javaClass.getMethod("getCustomEmojis").invoke(companion) as StoreEmojiCustom
    }

    /** Any Nitro tier, read from the field: plugins that fake Nitro patch its getter, and Discord would refuse it. */
    private fun hasNitro(): Boolean {
        val tier = MeUser::class.java.getDeclaredField("premiumTier").apply { isAccessible = true }
            .get(StoreStream.getUsers().me)
        return tier == PremiumTier.TIER_0 || tier == PremiumTier.TIER_1 || tier == PremiumTier.TIER_2
    }

    /** Draws [emoji] in [image], from where Discord itself takes its picture. */
    fun show(image: SimpleDraweeView, emoji: ReactionEmoji) {
        try {
            val uri = if (emoji.id != null) {
                ModelEmojiCustom.getImageUri(emoji.id, emoji.animated, IMAGE_SIZE)
            } else {
                StoreStream.getEmojis().unicodeEmojiSurrogateMap[emoji.name]?.getImageUri(true, IMAGE_SIZE, image.context)
            }
            image.contentDescription = emoji.name
            if (uri != null) MGImages.setImage(image, uri)
        } catch (e: Throwable) {
            logger.error("Couldn't show the reaction emoji", e)
        }
    }

    /**
     * Discord's emoji picker, the one for reactions. [onPicked] gets the emoji as [ReactionEmoji.parse] reads it. With
     * Nitro it lists every server's emojis; without, the picker only unlocks those of the server you were last in.
     */
    fun pick(context: Context, onPicked: (String) -> Unit) {
        val manager = ChannelListParts.activityOf(context)?.supportFragmentManager ?: return
        val listener = object : EmojiPickerListener {
            override fun onEmojiPicked(emoji: Emoji) {
                onPicked(
                    // Not its messageContentReplacement: plugins that send emojis as links change that.
                    if (emoji is ModelEmojiCustom) {
                        "<${if (emoji.isAnimated) "a" else ""}:${emoji.name}:${emoji.id}>"
                    } else {
                        emoji.uniqueId
                    },
                )
            }
        }
        val from = if (hasNitro()) EmojiPickerContextType.Global.INSTANCE else EmojiPickerContextType.Chat.INSTANCE
        EmojiPickerNavigator.launchBottomSheet(manager, listener, from, null)
    }
}
