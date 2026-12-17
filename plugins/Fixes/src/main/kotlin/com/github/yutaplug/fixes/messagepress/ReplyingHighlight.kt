package com.github.yutaplug.fixes.messagepress

import android.graphics.Canvas
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.stores.StorePendingReplies
import com.discord.stores.StoreStream
import com.discord.utilities.color.ColorCompat
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapter
import com.discord.widgets.chat.list.model.WidgetChatListModel
import com.github.yutaplug.fixes.FixPatcher
import java.util.WeakHashMap

/**
 * Part of [MessagePressFix]. The message you're replying to stays highlighted until the reply is sent or cancelled, in
 * the color Discord flashes a message you jump to. Discord's own pending replies, one per channel, say which it is.
 */
internal class ReplyingHighlight(private val patcher: FixPatcher) : RecyclerView.ItemDecoration() {
    /** The chat lists it draws in, with their theme's color. */
    private val lists = WeakHashMap<RecyclerView, Int>()
    private val replies by lazy {
        // Only StoreStream's Companion has it, and from Kotlin that name means the nested class: read the field.
        (StoreStream::class.java.getField("Companion").get(null) as StoreStream.Companion).pendingReplies
    }

    fun start() {
        // Once per reply started, changed or ended.
        patcher.patch(
            StorePendingReplies::class.java.getDeclaredMethod("snapshotData"),
            Hook { Utils.mainThread.post { redraw() } },
        )
    }

    fun watch(list: RecyclerView) {
        if (lists.containsKey(list)) return
        val attribute = Utils.getResId("theme_chat_mention_background", "attr")
        lists[list] = ColorCompat.getThemedColor(list.context, attribute)
        list.addItemDecoration(this)
    }

    fun stop() {
        for (list in ArrayList(lists.keys)) list.removeItemDecoration(this)
        lists.clear()
    }

    private fun redraw() {
        for (list in ArrayList(lists.keys)) list.invalidate()
    }

    override fun onDraw(canvas: Canvas, parent: RecyclerView, state: RecyclerView.State) {
        // Only the chat itself: pins and search use the same adapter with other data.
        val chat = (parent.adapter as? WidgetChatListAdapter)?.data as? WidgetChatListModel ?: return
        val reply = replies.getPendingReply(chat.channelId) ?: return
        val color = lists[parent] ?: return
        MessageBlock.draw(canvas, parent, reply.originalMessage.id, color, 1f)
    }
}
