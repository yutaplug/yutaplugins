package com.github.yutaplug.fixes.reactionpopups

import android.app.Activity
import android.content.Context
import android.view.View
import com.aliucord.Utils
import com.aliucord.api.GatewayAPI
import com.aliucord.utils.SerializedName
import com.aliucord.wrappers.users.globalName
import com.discord.api.channel.Channel
import com.discord.api.channel.ChannelUtils
import com.discord.api.message.attachment.MessageAttachmentType
import com.discord.api.presence.ClientStatus
import com.discord.models.domain.ModelUserRelationship
import com.discord.models.message.Message
import com.discord.stores.StoreStream
import com.discord.utilities.icon.IconUtils
import com.discord.utilities.textprocessing.DiscordParser
import com.discord.utilities.textprocessing.MessagePreprocessor
import com.discord.utilities.textprocessing.MessageRenderContext
import com.discord.widgets.notice.NoticePopup
import com.facebook.drawee.span.DraweeSpanStringBuilder
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixChoice
import com.github.yutaplug.fixes.OpenActivities
import com.github.yutaplug.fixes.dmpreviews.PreviewWords
import com.github.yutaplug.fixes.friendnicknames.FriendNicknamesFix
import com.github.yutaplug.fixes.notifications.NotificationSettings

/**
 * Discord's popup at the top of the screen for reactions to your messages, under the rules its message popups follow:
 * not with in-app notifications off, on Do Not Disturb, for the channel that's open, from people you blocked, or from
 * a muted server, category, channel or thread.
 *
 * The gateway's reaction event says who wrote the message (`message_author_id`), and in servers who reacted as a
 * member (`member`), which 126.21 reads neither of. So it works for messages that aren't loaded, and for members
 * Discord doesn't know yet, with their server nickname and server avatar.
 */
internal class ReactionPopupsFix :
    Fix(
        "ReactionNotifier",
        "Reaction popups",
        "Shows a popup at the top of the screen when someone reacts to one of your messages while you use the app. " +
            "Tapping it opens the message. Muted servers and channels don't show any, and neither does the channel " +
            "you have open.",
    ) {
    class ReactionAdded(
        @SerializedName("user_id") val userId: Long = 0,
        @SerializedName("channel_id") val channelId: Long = 0,
        @SerializedName("message_id") val messageId: Long = 0,
        @SerializedName("message_author_id") val authorId: Long = 0,
        @SerializedName("member") val member: Reactor? = null,
        @SerializedName("emoji") val emoji: Emoji? = null,
        @SerializedName("type") val type: Int = 0,
    )

    class Reactor(
        @SerializedName("nick") val nick: String? = null,
        @SerializedName("avatar") val avatar: String? = null,
        @SerializedName("user") val user: Account? = null,
    )

    class Account(
        @SerializedName("username") val username: String? = null,
        @SerializedName("global_name") val globalName: String? = null,
        @SerializedName("avatar") val avatar: String? = null,
    )

    class Emoji(
        @SerializedName("id") val id: String? = null,
        @SerializedName("name") val name: String? = null,
        @SerializedName("animated") val animated: Boolean = false,
    )

    private val from = FixChoice(
        "reactionPopupsFrom",
        "Show for",
        "Which messages of yours show a popup when they get a reaction.",
        listOf("All messages" to ALL, "Only direct messages" to DIRECT),
        ALL,
    )

    override val fixChoices get() = listOf(from)

    /** Read each time a reaction comes. */
    override fun onChoiceChanged(choice: FixChoice) {}

    /** The latest reactions shown, so taking one back and adding it again doesn't show it twice. Main thread only. */
    private val shown = object : LinkedHashMap<String, Boolean>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?) = size > MOST_REMEMBERED
    }

    override fun start(context: Context) {
        current = this
        listen()
    }

    override fun stop(context: Context) {
        if (current === this) current = null
        shown.clear()
    }

    private fun received(reaction: ReactionAdded) {
        val channel = StoreStream.getChannels().getChannel(reaction.channelId) ?: return
        val activity = OpenActivities.front() ?: return
        if (!isWanted(reaction, channel) || !isOnScreen(activity)) return
        val emoji = reaction.emoji ?: return
        val name = nameOf(reaction) ?: return
        if (shown.put("${reaction.messageId}:${reaction.userId}:${emoji.id ?: emoji.name}", true) != null) return

        val message = StoreStream.getMessages().getMessage(reaction.channelId, reaction.messageId)
        NoticePopup.`enqueue$default`(
            NoticePopup.INSTANCE,
            // One at a time per channel: Discord drops a popup while one of the same name is waiting or showing, so
            // a message many people react to at once doesn't fill the screen for minutes.
            "FixesReaction#${reaction.channelId}",
            name,
            placeOf(channel),
            textOf(activity, reaction, emoji, message),
            null,
            message?.let { pictureOf(it) },
            null,
            null,
            avatarOf(reaction, channel),
            null,
            null,
            SECONDS,
            null,
            null,
            { _: View -> StoreStream.getMessagesLoader().jumpToMessage(reaction.channelId, reaction.messageId) },
            DEFAULT_SCREENS or DEFAULT_CORNER_TAP,
            null,
        )
    }

    // region whether to show it

    private fun isWanted(reaction: ReactionAdded, channel: Channel): Boolean {
        val isDirect = !isInServer(channel)
        if (!isDirect && choiceOf(from) == DIRECT) return false
        if (reaction.channelId == StoreStream.getChannelsSelected().id) return false
        if (!NotificationSettings.device().isEnabledInApp) return false
        if (StoreStream.getPresences().localPresence?.status == ClientStatus.DND) return false
        if (StoreStream.getUserRelationships().relationships[reaction.userId] == ModelUserRelationship.TYPE_BLOCKED) return false
        return !isMuted(channel)
    }

    /** Muted itself, or through what it's in: a thread's channel, a channel's category, or the server. */
    private fun isMuted(channel: Channel): Boolean {
        if (stores.threadsJoined.getJoinedThread(channel.k())?.muted == true) return true
        val mutes = StoreStream.getUserGuildSettings().guildSettings[channel.i()] ?: return false
        if (isInServer(channel) && mutes.isMuted) return true
        var place: Channel? = channel
        var levels = 0
        while (place != null && levels++ < 3) {
            if (mutes.getChannelOverride(place.k())?.isMuted == true) return true
            place = if (place.u() == 0L) null else StoreStream.getChannels().getChannel(place.u())
        }
        return false
    }

    /** Not while the app is in the background: the popup would wait there and show when it's opened again. */
    private fun isOnScreen(activity: Activity): Boolean =
        activity.window?.peekDecorView()?.windowVisibility == View.VISIBLE

    private fun isInServer(channel: Channel) = channel.i() > 0L

    // endregion

    // region what it shows

    private fun nameOf(reaction: ReactionAdded): String? {
        val member = reaction.member
        val known = StoreStream.getUsers().users[reaction.userId]
        val nickname = if (member != null) {
            member.nick
        } else {
            (plugin.fixes.firstOrNull { it is FriendNicknamesFix } as FriendNicknamesFix?)?.nicknameOf(reaction.userId)
        }
        return firstWithText(nickname, member?.user?.globalName, known?.globalName, member?.user?.username, known?.username)
    }

    private fun firstWithText(vararg names: String?): String? {
        for (name in names) if (name != null && name.trim().isNotEmpty()) return name
        return null
    }

    /** Shown after the name: the server's channel or the group. A DM needs none. */
    private fun placeOf(channel: Channel): String? = when {
        isInServer(channel) -> "#${ChannelUtils.c(channel)}"
        channel.D() == GROUP -> ChannelUtils.c(channel)
        else -> null
    }

    private fun avatarOf(reaction: ReactionAdded, channel: Channel): String? {
        val member = reaction.member
        if (member?.avatar != null) {
            IconUtils.INSTANCE.getForGuildMember(member.avatar, channel.i(), reaction.userId, AVATAR_SIZE, false)
                ?.let { return it }
        }
        val avatar = if (member?.user != null) member.user.avatar else StoreStream.getUsers().users[reaction.userId]?.avatar
        // Without a discriminator, the default avatar is picked by the account's id, as Discord does now.
        return IconUtils.getForUser(reaction.userId, avatar, 0, false, AVATAR_SIZE)
    }

    private fun textOf(context: Context, reaction: ReactionAdded, emoji: Emoji, message: Message?): CharSequence {
        val drawn = if (emoji.id == null) {
            emoji.name ?: ""
        } else {
            "<${if (emoji.animated) "a" else ""}:${emoji.name ?: "_"}:${emoji.id}>"
        }
        val start = if (reaction.type == SUPER) "Super reacted with $drawn" else "Reacted with $drawn"
        val content = message?.content?.let { PreviewWords.oneLine(it) } ?: ""
        val text = if (content.isEmpty()) "$start to your message" else "$start: $content"
        return try {
            parse(context, text, message)
        } catch (e: Throwable) {
            logger.warn("Couldn't draw a reaction popup's text: $e")
            text
        }
    }

    /** Emojis, mentions and styles, by the parser Discord uses for the line above a reply. */
    private fun parse(context: Context, text: String, message: Message?): DraweeSpanStringBuilder {
        val me = StoreStream.getUsers().me.id
        val names = HashMap<Long, String>()
        message?.mentions?.forEach { user ->
            names[user.id] = StoreStream.getUsers().users[user.id]?.let { firstWithText(it.globalName, it.username) } ?: user.username
        }
        val roles = message?.guildId?.let { StoreStream.getGuilds().roles[it] } ?: emptyMap()
        val render = MessageRenderContext(context, me, true, names, StoreStream.getChannels().channelNames, roles)
        val preprocessor = MessagePreprocessor(me, emptyList(), emptyList(), false, null)
        return DiscordParser.parseChannelMessage(context, text, render, preprocessor, DiscordParser.ParserOptions.REPLY, false)
    }

    /** The message's first attachment when it's an image that isn't a spoiler, as in Discord's message popups. */
    private fun pictureOf(message: Message): String? {
        val file = message.attachments?.firstOrNull() ?: return null
        return if (file.e() == MessageAttachmentType.IMAGE && !file.h()) file.c() else null
    }

    // endregion

    private companion object {
        const val ALL = "all"
        const val DIRECT = "direct"

        /** `ReactionType.BURST` and `ChannelType.GROUP_DM`. */
        const val SUPER = 1
        const val GROUP = 3

        const val AVATAR_SIZE = 64
        const val SECONDS = 5
        const val MOST_REMEMBERED = 100

        /** enqueue's arguments left to Discord: the chat as its only screen, and nothing on a tap in the corner. */
        const val DEFAULT_SCREENS = 1 shl 12
        const val DEFAULT_CORNER_TAP = 1 shl 13

        /** Joined threads have no static getter. From Kotlin, `StoreStream.Companion` is the class, so the field is read. */
        val stores by lazy { StoreStream::class.java.getField("Companion").get(null) as StoreStream.Companion }

        @Volatile var current: ReactionPopupsFix? = null

        private var listening = false

        /** Aliucord has no way to stop listening, so it's done once and passed on to the fix while it's on. */
        fun listen() {
            if (listening) return
            listening = true
            GatewayAPI.onEvent("MESSAGE_REACTION_ADD", ReactionAdded::class.java) { reaction ->
                // Most reactions are to other people's messages, and end here.
                val fix = current ?: return@onEvent
                val me = StoreStream.getUsers().me?.id ?: return@onEvent
                if (reaction.authorId != me || reaction.userId == me) return@onEvent
                Utils.mainThread.post {
                    if (current !== fix) return@post
                    try {
                        fix.received(reaction)
                    } catch (e: Throwable) {
                        fix.logger.error("Couldn't show a reaction", e)
                    }
                }
            }
        }
    }
}
