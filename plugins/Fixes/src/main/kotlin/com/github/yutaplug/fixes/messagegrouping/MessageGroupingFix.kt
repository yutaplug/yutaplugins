package com.github.yutaplug.fixes.messagegrouping

import android.content.Context
import com.aliucord.patcher.PreHook
import com.discord.models.message.Message
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.discord.widgets.chat.list.entries.MessageEntry
import com.discord.widgets.chat.list.model.WidgetChatListModelMessages
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.forwardlook.ForwardLook

/**
 * Messages someone sends in a row are shown under one name and picture, like in newer Discord. 126.21 groups them too,
 * but starts over at any message with an attachment, embed or mention, after one with a sticker or invite, and after
 * every five messages.
 *
 * Discord decides it message by message while it builds the chat's list. That's a hook per message each time the list
 * is built, so this goes over the finished list once instead, and turns the rows that should be grouped into Discord's
 * own row without a name ([ChatListEntry.MESSAGE_MINIMAL]).
 */
internal class MessageGroupingFix :
    Fix(
        "Clump",
        "Message grouping",
        "Messages someone sends within a few minutes stay under one name and picture, also around images, embeds, " +
            "stickers and mentions, and however many there are. Discord started over at each of those.",
    ) {
    private val minimal = field("isMinimal")
    private val type = field("type")
    private val key = field("key")

    override fun start(context: Context) {
        val constructor = WidgetChatListModelMessages::class.java.declaredConstructors.first {
            it.parameterTypes.firstOrNull() == List::class.java
        }
        patcher.patch(
            constructor,
            PreHook { call ->
                val entries = call.args[0] as? List<*> ?: return@PreHook
                try {
                    group(entries)
                } catch (e: Throwable) {
                    logger.error("Couldn't group the chat's messages", e)
                }
            },
        )
    }

    override fun stop(context: Context) {}

    /** [entries] goes from the newest to the oldest. The rows were just made for this list, so they can be changed. */
    private fun group(entries: List<*>) {
        var previous: Message? = null
        var previousIsForward = false
        var i = entries.size - 1
        while (i >= 0) {
            val entry = entries[i--]
            if (entry is MessageEntry) {
                val message = entry.message
                val above = previous
                val isForward = ForwardLook.isForward(message)
                if (isForward != previousIsForward && !ForwardLook.isOn) {
                    // The FORWARDED tag next to the name says it for the whole group, unless forwards have their newer look.
                    // Discord itself groups some.
                    if (entry.type == ChatListEntry.MESSAGE_MINIMAL) change(entry, ChatListEntry.MESSAGE)
                } else if (above != null && entry.type == ChatListEntry.MESSAGE && belongTogether(above, message)) {
                    change(entry, ChatListEntry.MESSAGE_MINIMAL)
                }
                previous = message
                previousIsForward = isForward
            } else if (entry is ChatListEntry && endsGroup(entry.type)) {
                previous = null
            }
        }
    }

    /** Makes [entry] a row with a name or the one without, as Discord makes them. Its key starts with its type. */
    private fun change(entry: MessageEntry, newType: Int) {
        val newKey = newType.toString() + entry.key.substring(1)
        minimal.setBoolean(entry, newType == ChatListEntry.MESSAGE_MINIMAL)
        type.setInt(entry, newType)
        key.set(entry, newKey)
    }

    private fun belongTogether(above: Message, message: Message): Boolean {
        // A reply, a command's answer and the like show something above their name, so they need it.
        val sent = message.type
        if ((sent != NORMAL && sent != SENDING) || message.isInteraction) return false
        if (above.isSystemMessage && above.type != SENDING) return false
        // A thread's line goes from the picture of the message it was made from.
        if (above.hasThread() || message.hasThread()) return false

        val author = message.author ?: return false
        val authorAbove = above.author ?: return false
        if (author.id != authorAbove.id) return false
        // A webhook can post under another name each time.
        if (message.isWebhook && author.username != authorAbove.username) return false

        val time = message.timestamp?.g() ?: return false
        val timeAbove = above.timestamp?.g() ?: return false
        return time - timeAbove < MAX_GAP_MS
    }

    /**
     * Rows that stand between two messages instead of belonging to the one above (its images, embeds, reactions,
     * poll, ...): dates, the line for new messages, blocked messages, and what's shown under a command only you see
     * or a thread.
     */
    private fun endsGroup(type: Int): Boolean = when (type) {
        ChatListEntry.TIMESTAMP,
        ChatListEntry.NEW_MESSAGES,
        ChatListEntry.BLOCKED_MESSAGES,
        ChatListEntry.EPHEMERAL_MESSAGE,
        ChatListEntry.THREAD_EMBED,
        ChatListEntry.THREAD_STARTER_DIVIDER,
        ChatListEntry.DIVIDER,
        -> true
        else -> false
    }

    private fun field(name: String) = MessageEntry::class.java.getDeclaredField(name).apply { isAccessible = true }

    private companion object {
        const val NORMAL = 0
        const val SENDING = -1

        /** Seven minutes, the time 126.21 itself allows between two messages of a group. */
        const val MAX_GAP_MS = 7 * 60 * 1000L
    }
}
