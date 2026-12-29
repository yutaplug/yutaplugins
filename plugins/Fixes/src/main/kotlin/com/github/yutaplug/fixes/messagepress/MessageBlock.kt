package com.github.yutaplug.fixes.messagepress

import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import androidx.recyclerview.widget.RecyclerView
import com.discord.models.message.Message
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapter
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.discord.widgets.chat.list.entries.MessageEntry

/** Fills the whole width behind every row of one message in a chat list: its own row and the ones that go under it. */
internal object MessageBlock {
    /** Only used while drawing, on the main thread. */
    private val paint = Paint()

    /** [color]'s own alpha is multiplied by [shown], from 0 to 1. */
    fun draw(canvas: Canvas, list: RecyclerView, message: Long, color: Int, shown: Float) {
        val adapter = list.adapter as? WidgetChatListAdapter ?: return
        var top = Float.MAX_VALUE
        var bottom = -Float.MAX_VALUE
        var i = 0
        while (i < list.childCount) {
            val row = list.getChildAt(i++)
            if (!isPart(adapter, list, row, message)) continue
            top = Math.min(top, row.top + row.translationY)
            bottom = Math.max(bottom, row.bottom + row.translationY)
        }
        if (bottom <= top) return
        paint.color = color
        paint.alpha = Math.round((color ushr 24) * shown)
        canvas.drawRect(0f, top, list.width.toFloat(), bottom, paint)
    }

    /** Whether [row] is the message's: its own, or one that follows it in the list, which is newest first. */
    private fun isPart(adapter: WidgetChatListAdapter, list: RecyclerView, row: View, message: Long): Boolean {
        val position = list.getChildAdapterPosition(row)
        return position >= 0 && messageAt(adapter, position)?.id == message
    }

    /** The message the row at [position] belongs to, or null for a row that isn't part of one. */
    fun messageAt(adapter: WidgetChatListAdapter, position: Int): Message? {
        var at = position
        while (at < adapter.itemCount) {
            val entry = adapter.getItem(at++)
            if (entry is MessageEntry) return entry.message
            if (!follows(entry.type)) return null
        }
        return null
    }

    /** The kinds of rows that go under a message's first one. */
    private fun follows(type: Int): Boolean = when (type) {
        ChatListEntry.MESSAGE_ATTACHMENT,
        ChatListEntry.MESSAGE_EMBED,
        ChatListEntry.STICKER,
        ChatListEntry.REACTIONS,
        ChatListEntry.BOT_UI_COMPONENT,
        ChatListEntry.EPHEMERAL_MESSAGE,
        ChatListEntry.THREAD_EMBED,
        ChatListEntry.GAME_INVITE,
        ChatListEntry.SPOTIFY_LISTEN_TOGETHER,
        ChatListEntry.INVITE,
        ChatListEntry.GIFT,
        ChatListEntry.GUILD_TEMPLATE,
        ChatListEntry.STAGE_INVITE,
        ChatListEntry.GUILD_SCHEDULED_EVENT_INVITE,
        ChatListEntry.STICKER_GREET,
        ChatListEntry.STICKER_GREET_COMPACT,
        -> true
        else -> false
    }
}
