package com.github.yutaplug.fixes.messagegestures

import android.app.Activity
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModelProvider
import com.aliucord.Logger
import com.aliucord.Utils
import com.discord.api.channel.Channel
import com.discord.api.channel.ChannelUtils
import com.discord.models.message.Message
import com.discord.stores.StorePendingReplies
import com.discord.stores.StoreStream
import com.discord.widgets.chat.input.AppFlexInputViewModel
import com.discord.widgets.chat.list.actions.WidgetChatListActions
import com.discord.widgets.chat.list.entries.AttachmentEntry
import com.discord.widgets.chat.list.entries.EmbedEntry
import com.discord.widgets.chat.list.entries.MessageEntry
import com.discord.widgets.chat.list.entries.ReactionsEntry
import com.discord.widgets.chat.list.entries.StickerEntry
import com.github.yutaplug.fixes.OpenActivities

/**
 * Replying to and editing a message without its long-press menu, the way that menu's Reply and Edit rows do it, for
 * Tap tap and Swipe to reply and edit.
 */
internal object QuickActions {
    private val logger = Logger("Fixes/QuickActions")

    /** Message types that can be replied to and edited: normal messages, replies, and slash and app commands. */
    private const val DEFAULT = 0
    private const val REPLY = 19
    private const val SLASH_COMMAND = 20
    private const val CONTEXT_MENU_COMMAND = 23

    private const val SEND_MESSAGES = 1L shl 11
    private const val READ_MESSAGE_HISTORY = 1L shl 16

    /** StoreStream's companion, which has the pending replies store (there's no static getter for it). */
    private val storeCompanion: Any? by lazy {
        try {
            StoreStream::class.java.getDeclaredField("Companion").apply { isAccessible = true }.get(null)
        } catch (e: Throwable) {
            logger.error("Couldn't find StoreStream's companion", e)
            null
        }
    }

    /** The message a chat list row belongs to: its text, attachments, embeds, stickers or reactions. */
    fun messageOf(entry: Any?): Message? = when (entry) {
        is MessageEntry -> entry.message
        is AttachmentEntry -> entry.message
        is EmbedEntry -> entry.message
        is StickerEntry -> entry.message
        is ReactionsEntry -> entry.message
        else -> null
    }

    private fun isSent(message: Message): Boolean = !message.isLocal && !message.isFailed

    private fun isOwn(message: Message): Boolean = try {
        message.author?.id == StoreStream.getUsers().me.id
    } catch (_: Throwable) {
        false
    }

    fun canEdit(message: Message): Boolean {
        if (!isSent(message) || !isOwn(message)) return false
        val type = message.type ?: DEFAULT
        return type == DEFAULT || type == REPLY
    }

    fun canReply(message: Message): Boolean {
        if (!isSent(message)) return false
        val type = message.type ?: DEFAULT
        if (type != DEFAULT && type != REPLY && type != SLASH_COMMAND && type != CONTEXT_MENU_COMMAND) return false
        val channel = StoreStream.getChannels().getChannel(message.channelId) ?: return false
        // DMs and group DMs: anyone in them can reply, except in Discord's own system DM.
        if (ChannelUtils.B(channel)) return !ChannelUtils.E(channel)
        val permissions = StoreStream.getPermissions().permissionsByChannel[message.channelId] ?: return true
        return permissions and SEND_MESSAGES != 0L && permissions and READ_MESSAGE_HISTORY != 0L
    }

    /** Starts a reply, mentioning the author unless it's you or a webhook, like the menu's Reply. */
    fun reply(message: Message): Boolean {
        val channel: Channel = StoreStream.getChannels().getChannel(message.channelId) ?: return false
        val stores = storeCompanion ?: return false
        return try {
            val replies = stores.javaClass.getMethod("getPendingReplies").invoke(stores) as StorePendingReplies
            val own = isOwn(message)
            val mention = !message.isWebhook && !own
            val showToggle = !ChannelUtils.B(channel) && !message.isWebhook && !own
            replies.onCreatePendingReply(channel, message, mention, showToggle)
            true
        } catch (e: Throwable) {
            logger.error("Couldn't start a reply", e)
            false
        }
    }

    /**
     * Starts editing, through the message menu's own `editMessage`: it turns the message's mentions, channels and
     * emojis back into what was typed before putting it in the chat box. It only uses the stores, so a menu that's
     * never shown does it.
     */
    fun edit(message: Message): Boolean = try {
        WidgetChatListActions::class.java.getDeclaredMethod("editMessage", Message::class.java)
            .apply { isAccessible = true }
            .invoke(WidgetChatListActions(), message)
        true
    } catch (e: Throwable) {
        logger.error("Couldn't start editing", e)
        false
    }

    /** Edits [message] when [preferEdit] and it's yours, otherwise replies to it. False when neither can be done. */
    fun replyOrEdit(message: Message, preferEdit: Boolean): Boolean = when {
        preferEdit && canEdit(message) -> edit(message)
        canReply(message) -> reply(message)
        else -> false
    }

    /** Opens the keyboard on the chat box, once the reply or edit has reached it. */
    fun openKeyboard(activity: Activity?) {
        val screen = (activity ?: OpenActivities.front()) as? FragmentActivity ?: return
        Utils.mainThread.postDelayed({
            try {
                ViewModelProvider(screen).get(AppFlexInputViewModel::class.java).showKeyboardAndHideExpressionTray()
            } catch (e: Throwable) {
                logger.error("Couldn't open the keyboard", e)
            }
        }, KEYBOARD_DELAY)
    }

    private const val KEYBOARD_DELAY = 150L
}
