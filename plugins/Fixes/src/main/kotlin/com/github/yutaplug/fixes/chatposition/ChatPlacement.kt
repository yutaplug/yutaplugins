package com.github.yutaplug.fixes.chatposition

import android.view.View
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapter
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.discord.widgets.chat.list.entries.MessageEntry
import com.discord.widgets.chat.list.entries.NewMessagesEntry
import com.discord.widgets.chat.list.model.WidgetChatListModel

/**
 * Helpers for the chat's own list (not pins or search, which use the same adapter with other data): finding rows in
 * its entries and placing one at a given height. The list is laid out bottom up (newest first, reversed), so a row is
 * first scrolled into view the way Discord does, then moved by the difference once it's laid out.
 */
internal object ChatPlacement {
    /** The chat's model, or null for lists that aren't a channel's chat, or while its messages are loading. */
    fun chat(adapter: WidgetChatListAdapter): WidgetChatListModel? {
        val model = adapter.data as? WidgetChatListModel ?: return null
        return if (model.isLoadingMessages) null else model
    }

    /** The index of the message [id]'s row, or -1. */
    fun indexOfMessage(entries: List<ChatListEntry>, id: Long): Int {
        var i = 0
        while (i < entries.size) {
            val entry = entries[i]
            if (entry is MessageEntry && entry.message.id == id) return i
            i++
        }
        return -1
    }

    /** Whether any message at or before [id] is loaded (the list holds the message the unread ones follow). */
    fun reaches(entries: List<ChatListEntry>, id: Long): Boolean {
        var i = entries.size - 1
        while (i >= 0) {
            val entry = entries[i--]
            if (entry is MessageEntry) return entry.message.id <= id
        }
        return false
    }

    /** The index of the "New messages" divider, or -1. */
    fun indexOfDivider(entries: List<ChatListEntry>): Int {
        var i = 0
        while (i < entries.size) {
            if (entries[i] is NewMessagesEntry) return i
            i++
        }
        return -1
    }

    /**
     * Puts the row at [index] with its top [top] pixels under the list's top. Calls [done] once it's there, or once it
     * couldn't be (the row never got laid out).
     */
    fun place(adapter: WidgetChatListAdapter, index: Int, top: Int, done: () -> Unit) {
        val list = adapter.recycler
        val layout = adapter.layoutManager
        if (layout == null) {
            done()
            return
        }
        layout.scrollToPositionWithOffset(index, list.height / 2)
        settle(adapter, index, top, MAX_TRIES, done)
    }

    private fun settle(adapter: WidgetChatListAdapter, index: Int, top: Int, tries: Int, done: () -> Unit) {
        val list = adapter.recycler
        list.post {
            val row: View? = adapter.layoutManager?.findViewByPosition(index)
            if (row == null) {
                if (tries > 0) settle(adapter, index, top, tries - 1, done) else done()
                return@post
            }
            val by = row.top - (list.paddingTop + top)
            if (by != 0) list.scrollBy(0, by)
            done()
        }
    }

    /** Tells Discord a scroll it started is over, as its own scroll does when it finishes. */
    fun finish(scroll: WidgetChatListAdapter.ScrollToWithHighlight) {
        val onCompleted = scroll.onCompleted ?: return
        onCompleted.javaClass.getMethod("invoke").invoke(onCompleted)
    }

    private const val MAX_TRIES = 5
}
