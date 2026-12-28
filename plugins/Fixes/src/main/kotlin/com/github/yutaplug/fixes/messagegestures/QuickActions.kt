package com.github.yutaplug.fixes.messagegestures

import android.app.Activity
import android.view.View
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.ViewModelProvider
import com.aliucord.Logger
import com.aliucord.Utils
import com.discord.api.channel.Channel
import com.discord.api.channel.ChannelUtils
import com.discord.models.message.Message
import com.discord.stores.StorePendingReplies
import com.discord.stores.StoreStream
import com.discord.utilities.permissions.ManageMessageContext
import com.discord.widgets.chat.input.AppFlexInputViewModel
import com.discord.widgets.chat.list.actions.MessageActionDialogs
import com.discord.widgets.chat.list.actions.WidgetChatListActions
import com.discord.widgets.chat.list.entries.AttachmentEntry
import com.discord.widgets.chat.list.entries.BotUiComponentEntry
import com.discord.widgets.chat.list.entries.EmbedEntry
import com.discord.widgets.chat.list.entries.MessageEntry
import com.discord.widgets.chat.list.entries.ReactionsEntry
import com.discord.widgets.chat.list.entries.StickerEntry
import com.github.yutaplug.fixes.OpenActivities
import com.github.yutaplug.fixes.replykeyboard.ReplyKeyboardFix
import com.github.yutaplug.fixes.welcomereplies.WelcomeRepliesFix
import java.lang.ref.WeakReference
import java.lang.reflect.Proxy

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
        // A message's components (buttons, bot message layouts) are a row of their own.
        is BotUiComponentEntry -> entry.message
        else -> null
    }

    private fun isSent(message: Message): Boolean = !message.isLocal && !message.isFailed

    fun isOwn(message: Message): Boolean = try {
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
        val written = type == DEFAULT || type == REPLY || type == SLASH_COMMAND || type == CONTEXT_MENU_COMMAND
        if (!written && !(WelcomeRepliesFix.isOn && WelcomeRepliesFix.isWelcome(message))) return false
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
            if (ReplyKeyboardFix.isOn) openKeyboard(null)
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

    /** Whether the message menu would show Delete Message for [message]. */
    fun canDelete(message: Message): Boolean = manageContext(message)?.canDelete == true

    /**
     * What the message menu lets you do with [message]: Discord's own `ManageMessageContext.from`, given what the menu
     * gives it (your permissions, the server's 2FA level, DM, system DM and archived thread).
     */
    fun manageContext(message: Message): ManageMessageContext? = try {
        val channel = StoreStream.getChannels().getChannel(message.channelId)
        val guild = channel?.let { StoreStream.getGuilds().getGuild(it.i()) }
        val dm = channel != null && ChannelUtils.B(channel)
        val systemDm = channel != null && ChannelUtils.E(channel)
        val archived = channel?.B()?.b() == true
        ManageMessageContext.from(
            message,
            StoreStream.getPermissions().permissionsByChannel[message.channelId],
            StoreStream.getUsers().me,
            guild?.mfaLevel,
            dm,
            systemDm,
            archived,
        )
    } catch (e: Throwable) {
        logger.error("Couldn't check what can be done with a message", e)
        null
    }

    /**
     * Asks to delete [message] with the message menu's own confirmation (so No delete confirmation skips it too), which
     * deletes it through `StoreMessages.deleteMessage`. False when there's no screen to show it on.
     */
    fun confirmDelete(message: Message, activity: Activity?): Boolean {
        val screen = (activity ?: OpenActivities.front() ?: Utils.appActivity) as? FragmentActivity ?: return false
        return try {
            val confirm = MessageActionDialogs::class.java.declaredMethods.first {
                it.name == "showDeleteMessageConfirmation" && it.parameterTypes.size == 4 &&
                    it.parameterTypes[0] == FragmentManager::class.java && it.parameterTypes[2] == Message::class.java
            }
            // Discord's Function0, made as a proxy: Kotlin lambdas would go through renamed stdlib classes.
            val done = confirm.parameterTypes[3].let { type ->
                Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { self, method, args ->
                    when (method.name) {
                        "equals" -> self === args?.getOrNull(0)
                        "hashCode" -> System.identityHashCode(self)
                        "toString" -> "TapTapDelete"
                        else -> null
                    }
                }
            }
            confirm.invoke(MessageActionDialogs.INSTANCE, screen.supportFragmentManager, screen, message, done)
            true
        } catch (e: Throwable) {
            logger.error("Couldn't ask to delete a message", e)
            false
        }
    }

    /**
     * Opens the keyboard on the chat box, once the reply or edit has reached it and the chat is in front again: the
     * keyboard can't open while the message menu is still closing.
     */
    fun openKeyboard(activity: Activity?) {
        val screen = (activity ?: OpenActivities.front()) as? FragmentActivity ?: return
        openWhenInFront(WeakReference(screen), KEYBOARD_TRIES)
    }

    private fun openWhenInFront(ref: WeakReference<FragmentActivity>, tries: Int) {
        Utils.mainThread.postDelayed({
            val screen = ref.get()
            if (screen == null || screen.isFinishing) return@postDelayed
            if (!screen.hasWindowFocus()) {
                if (tries > 0) openWhenInFront(ref, tries - 1)
                return@postDelayed
            }
            // Not a screen with a chat box (the search preview).
            if (screen.findViewById<View>(Utils.getResId("text_input", "id")) == null) return@postDelayed
            try {
                ViewModelProvider(screen).get(AppFlexInputViewModel::class.java).showKeyboardAndHideExpressionTray()
            } catch (e: Throwable) {
                logger.error("Couldn't open the keyboard", e)
            }
        }, KEYBOARD_DELAY)
    }

    /** How many more times it's tried, [KEYBOARD_DELAY] apart, while something is still in front of the chat. */
    private const val KEYBOARD_TRIES = 8
    private const val KEYBOARD_DELAY = 150L
}
