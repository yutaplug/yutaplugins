package com.github.yutaplug.fixes.chatposition

import android.content.Context
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.models.message.Message
import com.discord.stores.StoreMessagesLoader
import com.discord.stores.StoreStream
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapter
import com.github.yutaplug.fixes.Fix

/**
 * Opening a channel with unread messages, Discord looks for the first one among the 50 newest messages it loads. With
 * more unread messages than that it isn't there, and Discord falls back to the 30th row from the bottom, in the middle
 * of them. When it is there, Discord puts it in the middle of the screen.
 *
 * Here, when the message the unread ones follow isn't loaded, the messages around it are loaded the way jumping to a
 * message does, and the "New messages" divider is put at the top of the screen, like newer Discord.
 */
internal class FirstUnreadFix :
    Fix(
        "FirstUnread",
        "Open at the first unread message",
        "Opening a channel with many unread messages starts at the first of them, at the top of the screen, instead " +
            "of somewhere in the middle of them.",
    ) {
    /** The channel whose unread messages are being loaded, and the message to show the divider after. */
    @Volatile private var loadingChannel = 0L

    @Volatile private var loadingTarget = 0L

    override fun start(context: Context) {
        val run = WidgetChatListAdapter.ScrollToWithHighlight::class.java.getDeclaredMethod("run")
        patcher.patch(
            run,
            PreHook { call ->
                try {
                    if (loadFirstUnread(call.thisObject as WidgetChatListAdapter.ScrollToWithHighlight)) call.result = null
                } catch (e: Throwable) {
                    logger.error("Couldn't load the first unread message", e)
                }
            },
        )
        patcher.patch(
            run,
            Hook { call ->
                try {
                    dividerToTop(call.thisObject as WidgetChatListAdapter.ScrollToWithHighlight)
                } catch (e: Throwable) {
                    logger.error("Couldn't show the first unread message at the top", e)
                }
            },
        )
        // Loading around a message that's gone (deleted since) would make Discord mark the channel read instead.
        patcher.patch(
            StoreMessagesLoader::class.java.getDeclaredMethod(
                "handleLoadedMessages",
                List::class.java,
                Long::class.javaPrimitiveType,
                Long::class.javaPrimitiveType,
                java.lang.Long::class.java,
                java.lang.Long::class.java,
            ),
            PreHook { call ->
                val target = loadingTarget
                if (target == 0L || call.args[1] as Long != loadingChannel || call.args[2] as Long != target) return@PreHook
                @Suppress("UNCHECKED_CAST")
                val loaded = call.args[0] as List<Message>
                if (loaded.isEmpty() || loaded.any { it.id == target }) return@PreHook
                // The newest message before it, else the oldest loaded: the divider is found either way.
                val stand = loaded.filter { it.id < target }.maxByOrNull { it.id } ?: loaded.minByOrNull { it.id }!!
                loadingTarget = stand.id
                call.args[2] = stand.id
            },
        )
    }

    override fun stop(context: Context) {
        loadingChannel = 0L
        loadingTarget = 0L
    }

    /** When opening a channel whose first unread message isn't loaded: loads it, and tells Discord this scroll is over. */
    private fun loadFirstUnread(scroll: WidgetChatListAdapter.ScrollToWithHighlight): Boolean {
        if (scroll.messageId != 0L) return false
        val chat = ChatPlacement.chat(scroll.adapter) ?: return false
        val marker = chat.newMessagesMarkerMessageId
        val entries = chat.list
        if (marker <= 0L || entries.isEmpty() || ChatPlacement.reaches(entries, marker)) return false
        loadingChannel = chat.channelId
        loadingTarget = marker
        StoreStream.getMessagesLoader().jumpToMessage(chat.channelId, marker)
        ChatPlacement.finish(scroll)
        return true
    }

    /** After Discord's scroll to the unread messages found the divider (in the screen's middle): moves it to the top. */
    private fun dividerToTop(scroll: WidgetChatListAdapter.ScrollToWithHighlight) {
        val chat = ChatPlacement.chat(scroll.adapter) ?: return
        val id = scroll.messageId
        val loaded = id != 0L && chat.channelId == loadingChannel && id == loadingTarget
        if (id != 0L && !loaded) return
        if (chat.newMessagesMarkerMessageId <= 0L) return
        val divider = ChatPlacement.indexOfDivider(chat.list)
        // Discord's scroll hasn't found it yet: it tries again, and so does this.
        if (divider < 0 || scroll.adapter.layoutManager?.findViewByPosition(divider) == null) return
        if (loaded) {
            loadingChannel = 0L
            loadingTarget = 0L
        }
        ChatPlacement.place(scroll.adapter, divider, 0) {}
    }
}
