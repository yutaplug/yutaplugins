package com.github.yutaplug.fixes.notificationtext

import android.content.Context
import android.text.SpannableStringBuilder
import androidx.core.app.Person
import com.aliucord.patcher.Hook
import com.discord.api.message.activity.MessageActivityType
import com.discord.stores.StoreStream
import com.discord.utilities.fcm.NotificationData
import com.github.yutaplug.fixes.Fix
import java.lang.reflect.Field

/**
 * Android's notifications for messages, when their text is missing:
 *
 * - 126.21 only shows a push's `message_content`, which is empty for a message with just an embed, Components v2, a
 *   poll or a newer sticker. The push has those too (`message`), so a text is made from them ([PushSummary]) once,
 *   when the push is read, and kept as its content. Discord saves it with the notification, for the next message's.
 * - What the message is ("replied to X", "used /command") is put after the sender's name. A collapsed notification has
 *   two lines, so when that didn't fit on one, there was none left for the text. A long one goes under the text.
 * - An ended poll's push has the account's name and avatar of who made it, not the server's ([PollEnd]).
 */
internal class NotificationTextFix :
    Fix(
        "NotificationText",
        "Message notifications",
        "Fixes notifications from Android that don't show the message: ones with only an embed, a bot's layout, a poll " +
            "or a sticker were empty, and a long \"replied to\" line left no room for the text until you expanded it.",
    ) {
    private val content = field("messageContent")
    private val messageType = field("messageType")
    private val activityType = field("messageActivityType")
    private val username = field("userUsername")
    private val subtitle = field("subtitle")
    private val guildAvatar = field("guildMemberAvatar")

    override fun start(context: Context) {
        patcher.patch(
            NotificationData::class.java.getDeclaredConstructor(Map::class.java),
            Hook { call ->
                try {
                    @Suppress("UNCHECKED_CAST")
                    fill(call.thisObject as NotificationData, call.args[0] as Map<String, String>)
                } catch (e: Throwable) {
                    logger.error("Couldn't make a notification's text", e)
                }
            },
        )
        patcher.patch(
            NotificationData::class.java.getDeclaredMethod("getContent", Context::class.java),
            Hook { call ->
                val data = call.thisObject as NotificationData
                if (data.type != NotificationData.TYPE_MESSAGE_CREATE) return@Hook
                // Ours is plain already: Discord's formatter would take marks out of it.
                val made = (content.get(data) as String?)?.takeIf { it.startsWith(MADE) }?.substring(MADE.length)
                val text = made ?: call.result as CharSequence? ?: ""
                val under = longSubtitle(data)
                if (under != null) {
                    val both = SpannableStringBuilder(text)
                    if (both.isNotEmpty()) both.append('\n')
                    call.result = both.append(under)
                } else if (made != null) {
                    call.result = made
                }
            },
        )
        patcher.patch(
            NotificationData::class.java.getDeclaredMethod("getSender", Context::class.java),
            Hook { call ->
                val data = call.thisObject as NotificationData
                if (longSubtitle(data) == null) return@Hook
                val sender = call.result as Person? ?: return@Hook
                call.result = sender.toBuilder()
                    .setName(username.get(data) as String)
                    .setKey(data.userId.toString())
                    .build()
            },
        )
    }

    override fun stop(context: Context) {}

    private fun fill(data: NotificationData, push: Map<String, String>) {
        if (data.type != NotificationData.TYPE_MESSAGE_CREATE) return
        val poll = if (messageType.getInt(data) == POLL_RESULT) PollEnd(data, logger) else null
        if (poll != null) useServerProfile(data, poll)
        if (data.sticker != null || (content.get(data) as String?)?.trim()?.isNotEmpty() == true) return
        // Discord has its own texts for these.
        if (messageType.getInt(data) == USER_JOIN || activityType.get(data) == MessageActivityType.JOIN) return
        content.set(data, MADE + PushSummary(push, ::nameOf) { poll?.result() }.build())
    }

    private fun useServerProfile(data: NotificationData, poll: PollEnd) {
        if (guildAvatar.get(data) != null) return
        try {
            val profile = poll.profile() ?: return
            profile.nick?.let { username.set(data, it) }
            profile.avatar?.let { guildAvatar.set(data, it) }
        } catch (e: Exception) {
            logger.warn("Couldn't get the server profile for an ended poll's notification: $e")
        }
    }

    /** The part after the sender's name, when both don't surely fit on one line. */
    private fun longSubtitle(data: NotificationData): String? {
        if (data.type != NotificationData.TYPE_MESSAGE_CREATE || messageType.getInt(data) == USER_JOIN) return null
        val part = (subtitle.get(data) as String?)?.trim() ?: return null
        val name = username.get(data) as String? ?: return null
        return part.takeIf { it.isNotEmpty() && name.length + 1 + it.length > ONE_LINE }
    }

    /** A push can start the app, before Discord has loaded anything: then there's no name. */
    private fun nameOf(kind: String, id: Long): String? = try {
        when (kind) {
            "@" -> StoreStream.getUsers().users[id]?.username
            "#" -> StoreStream.getChannels().getChannel(id)?.let { com.discord.api.channel.ChannelUtils.c(it) }
            else -> null
        }?.takeIf { it.isNotEmpty() }
    } catch (_: Throwable) {
        null
    }

    private companion object {
        /** Starts a text made here (an invisible character), also in the ones Discord saved. */
        const val MADE = "\u2063"
        const val USER_JOIN = 7
        const val POLL_RESULT = 46

        /** Discord's longest name, so a name with its part takes no more room than a name alone can. */
        const val ONE_LINE = 32

        fun field(name: String): Field = NotificationData::class.java.getDeclaredField(name).apply { isAccessible = true }
    }
}
