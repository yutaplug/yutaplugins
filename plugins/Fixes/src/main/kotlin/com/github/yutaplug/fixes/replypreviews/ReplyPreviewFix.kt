package com.github.yutaplug.fixes.replypreviews

import android.content.Context
import android.widget.TextView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.models.message.Message
import com.discord.stores.StoreMessageReplies
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemMessage
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.discord.widgets.chat.list.entries.MessageEntry
import com.github.yutaplug.fixes.Fix

/**
 * The line above a reply says "Tap to see attachment" when the message replied to has nothing to quote. Discord only
 * checks for that when the message has no text at all, and missed two cases:
 * - a GIF, or a link that shows as just its picture or video (also inside a forward): the text is the link, which
 *   the preview's parser takes out because the embed already shows it, so the line was left empty;
 * - a message that's only components (a Components v2 layout, a Checkpoint card, buttons with no text): on some
 *   versions of the app the line kept the text it had, empty or, in a reused row, another message's.
 *
 * The same hook fixes what tapping that line does ([ReplyTaps]).
 *
 * Hooked on the public `onConfigure`, after Discord's own preview (its method is private, so ART can inline it).
 */
internal class ReplyPreviewFix :
    Fix(
        "ReplyPreviews",
        "Reply previews",
        "Replies to a GIF, an image or video link, or a forward of one say \"Tap to see attachment\" above them, like " +
            "replies to other attachments, instead of nothing. Tapping a reply to someone you blocked says so instead of " +
            "jumping to a wrong message.",
    ) {
    private val textId by lazy { Utils.getResId("chat_list_adapter_item_text_reply_content", "id") }
    private val noTextId by lazy { Utils.getResId("reply_quote_no_text_content_mobile", "string") }

    /** Discord's private setter for the line's grey italic text. */
    private val setNote by lazy {
        WidgetChatListAdapterItemMessage::class.java
            .getDeclaredMethod("configureReplyContentWithResourceId", Integer.TYPE)
            .apply { isAccessible = true }
    }

    override fun start(context: Context) {
        patcher.patch(
            WidgetChatListAdapterItemMessage::class.java.getDeclaredMethod("onConfigure", Integer.TYPE, ChatListEntry::class.java),
            Hook { call ->
                val entry = call.args[1] as? MessageEntry ?: return@Hook
                val isReply = entry.message.type == REPLY && !entry.message.isInteraction
                val reply = if (isReply) entry.replyData else null
                try {
                    ReplyTaps.fix((call.thisObject as WidgetChatListAdapterItemMessage).itemView, reply)
                } catch (e: Throwable) {
                    logger.error("Couldn't fix a reply's tap", e)
                }
                if (reply == null) return@Hook
                if (reply.isRepliedUserBlocked || reply.messageState !is StoreMessageReplies.MessageState.Loaded) return@Hook
                val replied = reply.messageEntry?.message ?: return@Hook
                try {
                    val row = call.thisObject as WidgetChatListAdapterItemMessage
                    if (noTextId != 0 && missed(row, replied)) setNote.invoke(row, noTextId)
                } catch (e: Throwable) {
                    logger.error("Couldn't fill a reply preview", e)
                }
            },
        )
    }

    private fun missed(row: WidgetChatListAdapterItemMessage, replied: Message): Boolean {
        if (!replied.content.isNullOrEmpty()) {
            if (!replied.hasEmbeds()) return false
            val line = row.itemView.findViewById<TextView>(textId) ?: return false
            return looksEmpty(line.text)
        }
        return !replied.components.isNullOrEmpty() && !replied.hasStickers()
    }

    /** Discord ends every parsed message with a zero-width space, also one with nothing else left in it. */
    private fun looksEmpty(text: CharSequence): Boolean {
        var i = 0
        while (i < text.length) {
            val char = text[i++]
            if (char > ' ' && char != ZERO_WIDTH_SPACE) return false
        }
        return true
    }

    override fun stop(context: Context) {}

    private companion object {
        /** Message type REPLY. */
        const val REPLY = 19

        const val ZERO_WIDTH_SPACE = '\u200B'
    }
}
