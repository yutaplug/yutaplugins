package com.github.yutaplug.fixes.chatposition

import android.content.Context
import com.aliucord.patcher.PreHook
import com.discord.stores.StoreStream
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapter
import com.discord.widgets.chat.list.entries.MessageEntry
import com.discord.widgets.chat.list.model.WidgetChatListModel
import com.github.yutaplug.fixes.Fix

/**
 * 126.21 never saves where a chat was scrolled to: coming back to a channel, it goes to its unread messages, or else
 * to the newest message loaded. After jumping to an older message (from search, a reply or a link), what's loaded is
 * the block around it, so coming back put you at that block's newest message, below the one you were reading.
 *
 * Here, when the chat switches to another channel, the message at the top of the screen and its height are saved for
 * the channel being left, unless it was at the bottom. Coming back with no new unread messages puts that message back
 * where it was, loading the messages around it first when they aren't loaded any more. Kept in memory only, for the
 * last [MAX_CHANNELS] channels.
 */
internal class ChatPositionFix :
    Fix(
        "ChatPosition",
        "Remember chat position",
        "Coming back to a channel returns to where you were in it, instead of a few messages below or the newest " +
            "message.",
    ) {
    private class Spot(val messageId: Long, val top: Int)

    private val spots = object : LinkedHashMap<Long, Spot>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Spot>?): Boolean = size > MAX_CHANNELS
    }

    /** The channel whose saved message is being loaded again. */
    private var loadingChannel = 0L

    override fun start(context: Context) {
        patcher.patch(
            WidgetChatListAdapter::class.java.getDeclaredMethod("setData", WidgetChatListAdapter.Data::class.java),
            PreHook { call ->
                try {
                    val adapter = call.thisObject as WidgetChatListAdapter
                    val next = call.args[0] as? WidgetChatListAdapter.Data ?: return@PreHook
                    val shown = adapter.data as? WidgetChatListModel ?: return@PreHook
                    if (next is WidgetChatListModel && shown.channelId != next.channelId) save(adapter, shown)
                } catch (e: Throwable) {
                    logger.error("Couldn't save the chat's position", e)
                }
            },
        )
        patcher.patch(
            WidgetChatListAdapter.ScrollToWithHighlight::class.java.getDeclaredMethod("run"),
            PreHook { call ->
                try {
                    if (restore(call.thisObject as WidgetChatListAdapter.ScrollToWithHighlight)) call.result = null
                } catch (e: Throwable) {
                    logger.error("Couldn't go back to the chat's position", e)
                }
            },
        )
    }

    override fun stop(context: Context) {
        spots.clear()
        loadingChannel = 0L
    }

    /** Saves the message at the top of the screen in [shown]'s channel, from the rows still showing it. */
    private fun save(adapter: WidgetChatListAdapter, shown: WidgetChatListModel) {
        val list = adapter.recycler
        val layout = adapter.layoutManager ?: return
        val entries = shown.list
        if (list.childCount == 0 || entries.isEmpty()) return
        // At the bottom, Discord's own choice (the newest message) is the same place.
        if (layout.findFirstCompletelyVisibleItemPosition() == 0) {
            spots.remove(shown.channelId)
            return
        }
        // The highest message row that starts on screen; when none does, the one reaching down from above it.
        var onScreen: Spot? = null
        var above: Spot? = null
        var i = 0
        while (i < list.childCount) {
            val row = list.getChildAt(i++)
            val position = list.getChildAdapterPosition(row)
            if (position < 0 || position >= entries.size) continue
            val entry = entries[position] as? MessageEntry ?: continue
            val top = row.top - list.paddingTop
            if (top >= 0) {
                if (onScreen == null || top < onScreen.top) onScreen = Spot(entry.message.id, top)
            } else if (above == null || top > above.top) {
                above = Spot(entry.message.id, top)
            }
        }
        val best = onScreen ?: above
        if (best != null) spots[shown.channelId] = best
    }

    /**
     * Instead of Discord's scroll when a channel opens (to its unread messages or the newest), goes back to the saved
     * message if there's one and nothing new is unread. Returns whether Discord's scroll was taken over.
     */
    private fun restore(scroll: WidgetChatListAdapter.ScrollToWithHighlight): Boolean {
        val chat = ChatPlacement.chat(scroll.adapter) ?: return false
        val channel = chat.channelId
        val spot = spots[channel] ?: return false
        val id = scroll.messageId
        val reloaded = id != 0L && channel == loadingChannel && id == spot.messageId
        if (id != 0L && !reloaded) return false
        if (chat.newMessagesMarkerMessageId > 0L) return false
        val index = ChatPlacement.indexOfMessage(chat.list, spot.messageId)
        if (index < 0) {
            if (reloaded) {
                // Loaded, yet not there: deleted since. Discord's own scroll goes on.
                loadingChannel = 0L
                spots.remove(channel)
                return false
            }
            loadingChannel = channel
            StoreStream.getMessagesLoader().jumpToMessage(channel, spot.messageId)
            ChatPlacement.finish(scroll)
            return true
        }
        loadingChannel = 0L
        ChatPlacement.place(scroll.adapter, index, spot.top) { ChatPlacement.finish(scroll) }
        return true
    }

    private companion object {
        const val MAX_CHANNELS = 100
    }
}
