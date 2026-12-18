package com.github.yutaplug.fixes.mediahold

import android.content.Context
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.patcher.Hook
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemAttachment
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemEmbed
import com.discord.widgets.chat.list.adapter.WidgetChatListItem
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.github.yutaplug.fixes.Fix
import java.util.WeakHashMap

/**
 * An attachment or embed row opens the message menu when held, but its image, video, file card, spoiler cover and
 * embed image each take taps themselves, and Android gives a long press only to the view under the finger, which has
 * nothing to do with it: holding them did nothing. After each such row is filled in, every view in it that takes taps
 * but not long presses passes a long press on to the row.
 */
internal class MediaHoldFix :
    Fix(
        "mediaHold",
        "Hold images for the message menu",
        "Holding an image, video, file or an embed's picture in chat opens the message's menu, like holding the rest " +
            "of the message. Before, nothing happened.",
    ) {
    /** The views given [toRow], so stop can take it back. */
    private val given = WeakHashMap<View, Boolean>()

    /** One listener for every view: holds nothing, finds the row from the view it gets. */
    private val toRow = View.OnLongClickListener { view ->
        var child = view
        var parent = view.parent
        while (parent is View && parent !is RecyclerView) {
            child = parent
            parent = parent.parent
        }
        parent is RecyclerView && child !== view && child.performLongClick()
    }

    override fun start(context: Context) {
        val afterBind = Hook { call -> give((call.thisObject as WidgetChatListItem).itemView) }
        for (row in arrayOf(WidgetChatListAdapterItemAttachment::class.java, WidgetChatListAdapterItemEmbed::class.java)) {
            patcher.patch(
                row.getDeclaredMethod("onConfigure", Integer.TYPE, ChatListEntry::class.java),
                afterBind,
            )
        }
    }

    override fun stop(context: Context) {
        for (view in ArrayList(given.keys)) {
            if (view == null) continue
            view.setOnLongClickListener(null)
            view.isLongClickable = false
        }
        given.clear()
    }

    /** Walks [row]'s views (not the row itself, which has Discord's own listener). */
    private fun give(row: View) {
        val group = row as? ViewGroup ?: return
        val pending = ArrayList<ViewGroup>()
        pending.add(group)
        while (pending.isNotEmpty()) {
            val parent = pending.removeAt(pending.size - 1)
            var i = 0
            while (i < parent.childCount) {
                val view = parent.getChildAt(i++)
                if (view.isClickable && !view.isLongClickable) {
                    view.setOnLongClickListener(toRow)
                    given[view] = true
                }
                if (view is ViewGroup) pending.add(view)
            }
        }
    }
}
