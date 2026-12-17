package com.github.yutaplug.fixes.messagepress

import android.graphics.Canvas
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.TransitionDrawable
import android.os.SystemClock
import android.view.View
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.patcher.Hook
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapter
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.discord.widgets.chat.list.entries.MessageEntry
import com.github.yutaplug.fixes.FixPatcher
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/**
 * Part of [MessagePressFix]. Jumping to a message (from a reply, a link, search or pins) flashes it. A message is several rows of the chat list
 * (its name and text, then one per attachment, embed, sticker and the reactions), and 126.21 only flashes the first,
 * a thin line when the message is just an image. Here Discord's flash is taken off that row and drawn by the list
 * behind all of the message's rows, in the same color and time.
 */
internal class JumpHighlight(private val patcher: FixPatcher) {
    private val lists = WeakHashMap<RecyclerView, Boolean>()
    private val flash = Flash()

    fun start() {
        // Once per jump (and a few more while the messages load).
        patcher.patch(
            WidgetChatListAdapter.ScrollToWithHighlight::class.java.getDeclaredMethod("run"),
            Hook { call -> takeOver((call.thisObject as WidgetChatListAdapter.ScrollToWithHighlight).adapter) },
        )
    }

    fun stop() {
        flash.clear()
        for (list in ArrayList(lists.keys)) list.removeItemDecoration(flash)
        lists.clear()
    }

    /** Finds the row Discord just started flashing, if it did: nothing else gives a row such a background. */
    private fun takeOver(adapter: WidgetChatListAdapter) {
        val list = adapter.recycler
        var i = 0
        while (i < list.childCount) {
            val row = list.getChildAt(i++)
            val background = row.background as? TransitionDrawable ?: continue
            val message = entryOf(adapter, row) as? MessageEntry ?: return
            val color = (background.getDrawable(background.numberOfLayers - 1) as? ColorDrawable)?.color ?: return
            row.background = null
            if (lists.put(list, true) == null) list.addItemDecoration(flash)
            flash.show(list, message.message.id, color)
            return
        }
    }

    private fun entryOf(adapter: WidgetChatListAdapter, row: View): ChatListEntry? {
        val position = adapter.recycler.getChildAdapterPosition(row)
        return if (position < 0 || position >= adapter.itemCount) null else adapter.getItem(position)
    }

    private inner class Flash : RecyclerView.ItemDecoration() {
        private var list: WeakReference<RecyclerView>? = null
        private var message = 0L
        private var color = 0
        private var since = 0L

        fun show(on: RecyclerView, id: Long, tint: Int) {
            list = WeakReference(on)
            message = id
            color = tint
            since = SystemClock.uptimeMillis()
            on.invalidate()
        }

        fun clear() {
            message = 0L
            list?.get()?.invalidate()
            list = null
        }

        override fun onDraw(canvas: Canvas, parent: RecyclerView, state: RecyclerView.State) {
            if (message == 0L || list?.get() !== parent) return
            val time = SystemClock.uptimeMillis() - since
            if (time >= 2 * FADE_MS) {
                message = 0L
                list = null
                return
            }
            val shown = if (time < FADE_MS) time / FADE_MS else 2 - time / FADE_MS
            MessageBlock.draw(canvas, parent, message, color, shown)
            parent.postInvalidateOnAnimation()
        }
    }

    private companion object {
        /** How long it takes to come up, and then to go away: as long as Discord's. */
        const val FADE_MS = 500f
    }
}
