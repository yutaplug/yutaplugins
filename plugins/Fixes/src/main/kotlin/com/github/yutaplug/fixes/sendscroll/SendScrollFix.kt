package com.github.yutaplug.fixes.sendscroll

import android.content.Context
import android.os.SystemClock
import com.aliucord.Utils
import com.aliucord.patcher.PreHook
import com.discord.models.message.Message
import com.discord.stores.StoreMessages
import com.discord.stores.StoreMessagesLoader
import com.discord.stores.StoreStream
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapter
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.discord.widgets.chat.list.entries.MessageEntry
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption

/**
 * Sending a message while scrolled up goes to the bottom, where the message is. 126.21 stays where it was. Each send is
 * remembered, and the chat update that brings the message in scrolls; nothing is looked at between sends.
 */
internal class SendScrollFix :
    Fix(
        "SendScroll",
        "Go to the bottom when sending",
        "Sending a message while you're scrolled up in a chat takes you to the bottom, like in newer Discord. When " +
            "you're far up, you stay where you are.",
    ) {
    private val always = FixOption(
        "sendScrollAlways",
        "However far up",
        "Goes to the bottom from anywhere in the chat, also after jumping to an old message.",
        false,
    )

    override val fixOptions get() = listOf(always)

    private class Sent(val channelId: Long) {
        val at = SystemClock.uptimeMillis()
    }

    /** The last message sent, until it's in the chat. Messages are sent from any thread. */
    @Volatile private var sent: Sent? = null

    private val detachedField by lazy {
        StoreMessagesLoader::class.java.getDeclaredField("detachedChannels").apply { isAccessible = true }
    }

    override fun start(context: Context) {
        // One for messages, one for slash commands.
        for (method in StoreMessages::class.java.declaredMethods) {
            if (method.name != "sendMessage") continue
            patcher.patch(
                method,
                PreHook { call ->
                    // Discord trying again by itself, not you sending something.
                    if (call.args.size > RETRIES && call.args[RETRIES] != null) return@PreHook
                    val first = call.args[0]
                    val channelId = if (first is Message) first.channelId else first as? Long ?: return@PreHook
                    onSend(channelId)
                },
            )
        }
        patcher.patch(
            WidgetChatListAdapter::class.java.getDeclaredMethod("setData", WidgetChatListAdapter.Data::class.java),
            PreHook { call ->
                val waiting = sent ?: return@PreHook
                try {
                    onUpdate(call.thisObject as WidgetChatListAdapter, call.args[0] as WidgetChatListAdapter.Data, waiting)
                } catch (e: Throwable) {
                    sent = null
                    logger.error("Couldn't go to the bottom of the chat", e)
                }
            },
        )
    }

    override fun stop(context: Context) {
        sent = null
    }

    private fun onSend(channelId: Long) {
        if (!isDetached(channelId)) {
            sent = Sent(channelId)
        } else if (isOptionOn(always)) {
            // The newest messages aren't loaded: what Discord's Jump to Present does.
            Utils.mainThread.post {
                if (StoreStream.getChannelsSelected().id == channelId) StoreStream.getMessagesLoader().requestNewestMessages()
            }
        }
    }

    /** Whether the chat holds older messages only, after jumping to one. */
    private fun isDetached(channelId: Long): Boolean = try {
        (detachedField.get(StoreStream.getMessagesLoader()) as? Set<*>)?.contains(channelId) == true
    } catch (e: Throwable) {
        logger.warn("Couldn't tell whether the newest messages are loaded: ${e.message}")
        false
    }

    private fun onUpdate(chat: WidgetChatListAdapter, next: WidgetChatListAdapter.Data, waiting: Sent) {
        if (SystemClock.uptimeMillis() - waiting.at > WAIT_MS) {
            sent = null
            return
        }
        val shown = chat.data
        if (next.channelId != waiting.channelId || shown.channelId != next.channelId) return
        if (!hasNewOfMine(shown.list, next.list, next.userId)) return
        sent = null
        val row = chat.layoutManager?.findFirstVisibleItemPosition() ?: return
        if (row > NEAR_ROWS && !isOptionOn(always)) return
        goDown(chat, next, APPLY_TRIES)
    }

    /** Whether [after] has a message by [userId] that [before] doesn't: one being sent, or one newer than all of them. */
    private fun hasNewOfMine(before: List<ChatListEntry>, after: List<ChatListEntry>, userId: Long): Boolean {
        val known = HashSet<Long>()
        var newest = 0L
        for (entry in before) {
            if (entry !is MessageEntry) continue
            known.add(entry.message.id)
            if (!entry.message.isLocal) newest = Math.max(newest, entry.message.id)
        }
        for (entry in after) {
            val message = (entry as? MessageEntry ?: continue).message
            if (message.id in known || message.author?.id != userId) continue
            if (message.isLocal || message.id > newest) return true
        }
        return false
    }

    /** Scrolls once the list has [data]'s rows: it works out what changed on another thread first. */
    private fun goDown(chat: WidgetChatListAdapter, data: WidgetChatListAdapter.Data, tries: Int) {
        val list = chat.recycler
        list.postDelayed(
            {
                if (chat.data.channelId != data.channelId) return@postDelayed
                if (chat.internalData !== chat.data.list && tries > 0) {
                    goDown(chat, data, tries - 1)
                } else {
                    list.stopScroll()
                    chat.layoutManager?.scrollToPositionWithOffset(0, 0)
                }
            },
            APPLY_MS,
        )
    }

    private companion object {
        /** Where `sendMessage` has how many times the message was tried before: null for a new one. */
        const val RETRIES = 13

        /** How many rows up is still near: about as many messages as Discord loads at once. */
        const val NEAR_ROWS = 50

        const val WAIT_MS = 10_000L
        const val APPLY_MS = 16L
        const val APPLY_TRIES = 30
    }
}
