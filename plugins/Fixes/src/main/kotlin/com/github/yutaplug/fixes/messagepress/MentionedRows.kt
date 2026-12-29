package com.github.yutaplug.fixes.messagepress

import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.discord.utilities.color.ColorCompat
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapter
import com.discord.widgets.chat.list.adapter.WidgetChatListItemKt
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.github.yutaplug.fixes.ThemeUi
import java.util.WeakHashMap

/**
 * Part of [MessagePressFix]. Each row of a message that mentions you draws its own piece of the highlight, but
 * 126.21's rows for stickers, gifts and invites have no view for it, which left a hole in it. The list draws it
 * behind those rows, over their whole width and margins, in the colors the other rows have.
 */
internal class MentionedRows : RecyclerView.ItemDecoration() {
    private class Look(val mention: Int, val mentionEdge: Int, val hidden: Int, val hiddenEdge: Int, val edge: Float)

    /** The chat lists it draws in, with their theme's colors. */
    private val lists = WeakHashMap<RecyclerView, Look>()
    private val paint = Paint()

    fun watch(list: RecyclerView) {
        if (lists.containsKey(list)) return
        val context = list.context
        lists[list] = Look(
            ColorCompat.getThemedColor(context, Utils.getResId("theme_chat_mentioned_me", "attr")),
            ColorCompat.getColor(context, Utils.getResId("status_yellow_500", "color")),
            ColorCompat.getThemedColor(context, Utils.getResId("colorBackgroundModifierHover", "attr")),
            ColorCompat.getThemedColor(context, Utils.getResId("color_brand", "attr")),
            ThemeUi.dp(context, EDGE_DP).toFloat(),
        )
        list.addItemDecoration(this)
    }

    fun stop() {
        for (list in ArrayList(lists.keys)) list.removeItemDecoration(this)
        lists.clear()
    }

    override fun onDraw(canvas: Canvas, parent: RecyclerView, state: RecyclerView.State) {
        val adapter = parent.adapter as? WidgetChatListAdapter ?: return
        var i = 0
        while (i < parent.childCount) {
            val row = parent.getChildAt(i++)
            val position = parent.getChildAdapterPosition(row)
            if (position < 0 || position >= adapter.itemCount) continue
            if (hasNoHighlight(adapter.getItem(position).type)) drawBehind(canvas, parent, adapter, row, position)
        }
    }

    private fun drawBehind(canvas: Canvas, list: RecyclerView, adapter: WidgetChatListAdapter, row: View, position: Int) {
        val look = lists[list] ?: return
        val message = MessageBlock.messageAt(adapter, position) ?: return
        // The same choice as Discord's configureCellHighlight.
        val hidden = message.isEphemeralMessage || message.isFailed
        if (!hidden && !WidgetChatListItemKt.isUserMentioned(adapter, message)) return
        val margins = row.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        val top = row.top - margins.topMargin + row.translationY
        val bottom = row.bottom + margins.bottomMargin + row.translationY
        paint.color = if (hidden) look.hidden else look.mention
        canvas.drawRect(0f, top, list.width.toFloat(), bottom, paint)
        paint.color = if (hidden) look.hiddenEdge else look.mentionEdge
        canvas.drawRect(0f, top, look.edge, bottom, paint)
    }

    /** The kinds of rows that belong to a message, but whose layout has no highlight. */
    private fun hasNoHighlight(type: Int): Boolean = when (type) {
        ChatListEntry.STICKER,
        ChatListEntry.INVITE,
        ChatListEntry.GIFT,
        ChatListEntry.GUILD_TEMPLATE,
        ChatListEntry.GAME_INVITE,
        ChatListEntry.STAGE_INVITE,
        ChatListEntry.GUILD_SCHEDULED_EVENT_INVITE,
        ChatListEntry.SPOTIFY_LISTEN_TOGETHER,
        -> true
        else -> false
    }

    private companion object {
        /** The width of the line at the highlight's left edge, as in Discord's rows. */
        const val EDGE_DP = 2
    }
}
