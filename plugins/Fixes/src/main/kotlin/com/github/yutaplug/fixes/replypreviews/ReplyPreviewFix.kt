package com.github.yutaplug.fixes.replypreviews

import android.content.Context
import android.widget.TextView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.models.message.Message
import com.discord.stores.StoreMessageReplies
import com.discord.stores.StoreMessagesLoader
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapter
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemMessage
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.discord.widgets.chat.list.entries.MessageEntry
import com.discord.widgets.chat.list.entries.NewMessagesEntry
import com.github.yutaplug.fixes.ChatRows
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.chatposition.ChatPlacement
import com.github.yutaplug.fixes.chatposition.UnreadBarJump
import de.robv.android.xposed.XC_MethodHook

/**
 * The line above a reply says "Tap to see attachment" when the message replied to has nothing to quote. Discord only
 * checks for that when the message has no text at all, and missed two cases:
 * - a GIF, or a link that shows as just its picture or video (also inside a forward): the text is the link, which
 *   the preview's parser takes out because the embed already shows it, so the line was left empty;
 * - a message that's only components (a Components v2 layout, a Checkpoint card, buttons with no text): on some
 *   versions of the app the line kept the text it had, empty or, in a reused row, another message's.
 *
 * The same hook fixes what tapping that line does ([ReplyTaps]), and two more fix where the tap goes: the server tag in
 * the line took taps meant for the line ([ReplyTaps.freeTag]), and jumping to the message right above the "New messages"
 * divider went to the divider instead ([messageNotDivider]).
 *
 * [HiddenJumps] is the option to jump to messages from people you blocked.
 *
 * [KeptReplies] keeps the line from turning into "Message could not be loaded." after a while.
 *
 * Hooked on the public `onConfigure`, after Discord's own preview (its method is private, so ART can inline it).
 */
internal class ReplyPreviewFix :
    Fix(
        "ReplyPreviews",
        "Reply previews",
        "Replies to a GIF, an image or video link, or a forward of one say \"Tap to see attachment\" above them, like " +
            "replies to other attachments, instead of nothing. Tapping a reply to someone you blocked says so instead of " +
            "jumping to a wrong message. Tapping the server tag there jumps like the rest of the line, and tapping a reply " +
            "to the message right above the \"New messages\" line jumps to it. Replies no longer change to \"Message could " +
            "not be loaded\" when the app has been open or connected for long.",
    ) {
    private val jumpToBlocked = FixOption(
        "replyJumpToBlocked",
        "Jump to blocked messages",
        "Tapping a reply to someone you blocked jumps to their message instead of telling you to unblock them first. " +
            "Links and other jumps to their messages work too. Also for people you ignored, when Hide blocked messages " +
            "hides them.",
        false,
    )

    override val fixOptions = listOf(jumpToBlocked)

    /** Null while that option is off. */
    private var hiddenJumps: HiddenJumps? = null

    private val keptReplies by lazy { KeptReplies(logger) }
    private val textId by lazy { Utils.getResId("chat_list_adapter_item_text_reply_content", "id") }
    private val noTextId by lazy { Utils.getResId("reply_quote_no_text_content_mobile", "string") }

    /** Discord's private setter for the line's grey italic text. */
    private val setNote by lazy {
        WidgetChatListAdapterItemMessage::class.java
            .getDeclaredMethod("configureReplyContentWithResourceId", Integer.TYPE)
            .apply { isAccessible = true }
    }

    override fun start(context: Context) {
        hiddenJumps = if (isOptionOn(jumpToBlocked)) HiddenJumps().also { it.start(patcher) } else null
        val configure = WidgetChatListAdapterItemMessage::class.java
            .getDeclaredMethod("onConfigure", Integer.TYPE, ChatListEntry::class.java)
        patcher.patch(
            configure,
            Hook { call ->
                val entry = call.args[1] as? MessageEntry ?: return@Hook
                val isReply = entry.message.type == REPLY && !entry.message.isInteraction
                val reply = if (isReply) entry.replyData else null
                try {
                    ReplyTaps.fix((call.thisObject as WidgetChatListAdapterItemMessage).itemView, reply, hiddenJumps)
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
        // Aliucord makes the tag tappable again after each bind, in a hook that runs after the one above: after-hooks
        // run from the lowest priority to the highest.
        patcher.patch(
            configure,
            object : XC_MethodHook(PRIORITY_HIGHEST) {
                override fun afterHookedMethod(call: MethodHookParam) {
                    val message = (call.args[1] as? MessageEntry)?.message ?: return
                    if (message.type == REPLY) ReplyTaps.freeTag((call.thisObject as WidgetChatListAdapterItemMessage).itemView)
                }
            },
        )
        // Private, but too long for ART to inline. Runs once per jump, and a few more times while messages load.
        patcher.patch(
            WidgetChatListAdapter.ScrollToWithHighlight::class.java.getDeclaredMethod("getNewMessageEntryIndex", List::class.java),
            Hook { call -> messageNotDivider(call) },
        )
        UnreadBarJump.patch(patcher)
        keptReplies.start(patcher)
    }

    /**
     * The "New messages" divider has the id of the message above it, the last one read. Looking for the row to jump to,
     * Discord takes the divider over a message with that id, also when the jump is to the message itself (a tapped
     * reply, a link, a pin): the divider is only scrolled to, never highlighted, so with both already on screen nothing
     * happened. A jump to the unread messages has no message id (0) and still goes to the divider, and so does tapping
     * the bar that counts them, which does have that id ([UnreadBarJump]).
     */
    private fun messageNotDivider(call: XC_MethodHook.MethodHookParam) {
        val scroll = call.thisObject as WidgetChatListAdapter.ScrollToWithHighlight
        val id = scroll.messageId
        if (id <= StoreMessagesLoader.SCROLL_TO_LATEST || UnreadBarJump.started(scroll)) return
        val found = call.result as? Int ?: return
        @Suppress("UNCHECKED_CAST")
        val entries = call.args[0] as List<ChatListEntry>
        if (hiddenJumps?.waits(scroll, entries) == true) {
            call.result = -1
            return
        }
        if (found < 0 || found >= entries.size || entries[found] !is NewMessagesEntry) return
        val message = ChatPlacement.indexOfMessage(entries, id)
        if (message >= 0) call.result = message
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

    override fun stop(context: Context) {
        hiddenJumps?.stop()
        hiddenJumps = null
    }

    /** The rows on screen get their taps when they're filled in. */
    override fun onOptionChanged(option: FixOption) {
        super.onOptionChanged(option)
        ChatRows.remake()
    }

    private companion object {
        /** Message type REPLY. */
        const val REPLY = 19

        const val ZERO_WIDTH_SPACE = '\u200B'
    }
}
