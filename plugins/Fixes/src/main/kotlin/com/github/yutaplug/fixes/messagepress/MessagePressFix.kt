package com.github.yutaplug.fixes.messagepress

import android.content.Context
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.models.message.Message
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapter
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemMessage
import com.discord.widgets.chat.list.entries.AttachmentEntry
import com.discord.widgets.chat.list.entries.BotUiComponentEntry
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.discord.widgets.chat.list.entries.EmbedEntry
import com.discord.widgets.chat.list.entries.MessageEntry
import com.discord.widgets.chat.list.entries.ReactionsEntry
import com.discord.widgets.chat.list.entries.StickerEntry
import com.github.yutaplug.fixes.Fix
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/**
 * 126.21 draws a message as several rows of the chat list (its name and text, then a row per attachment, embed,
 * sticker, button row and the reactions), and each row lights up on its own when pressed; some (embeds, stickers,
 * reactions) never do. Like newer Discord, pressing a message lights up all of it: when a row of a message shows
 * pressed, every row of that message on screen does too, until it's released.
 *
 * It only watches the touches the chat list already gets (one [RecyclerView.OnItemTouchListener] per list, which
 * never takes a touch), and does its work on a touch's start and end, never per frame or per row bind.
 */
internal class MessagePressFix :
    Fix(
        "WholeMessagePress",
        "Whole message presses",
        "Pressing a message lights up all of it (its text, attachments and embeds together), like newer Discord, " +
            "instead of only the part you touched.",
    ) {
    private val lists = WeakHashMap<RecyclerView, Boolean>()
    private val watcher = Watcher()
    private val handler = Handler(Looper.getMainLooper())

    private val selectableId by lazy { Utils.getResId("chat_list_adapter_item_selectable_background", "id") }

    override fun start(context: Context) {
        patcher.patch(
            WidgetChatListAdapterItemMessage::class.java,
            "onConfigure",
            arrayOf(Int::class.javaPrimitiveType!!, ChatListEntry::class.java),
            Hook { call ->
                val row = (call.thisObject as WidgetChatListAdapterItemMessage).itemView
                val list = row.parent as? RecyclerView
                if (list != null) watch(list) else row.post { (row.parent as? RecyclerView)?.let { watch(it) } }
            },
        )
    }

    override fun stop(context: Context) {
        watcher.release(0)
        handler.removeCallbacksAndMessages(null)
        for (list in ArrayList(lists.keys)) list.removeOnItemTouchListener(watcher)
        lists.clear()
    }

    private fun watch(list: RecyclerView) {
        if (lists.put(list, true) == null) list.addOnItemTouchListener(watcher)
    }

    /** The message a chat list row belongs to, or null for rows that aren't part of one (dividers, the start). */
    private fun messageOf(list: RecyclerView, row: View): Long? {
        val position = list.getChildAdapterPosition(row)
        if (position == RecyclerView.NO_POSITION) return null
        val adapter = list.adapter as? WidgetChatListAdapter ?: return null
        if (position >= adapter.itemCount) return null
        val message: Message = when (val entry = adapter.getItem(position)) {
            is MessageEntry -> entry.message
            is AttachmentEntry -> entry.message
            is EmbedEntry -> entry.message
            is StickerEntry -> entry.message
            is BotUiComponentEntry -> entry.message
            is ReactionsEntry -> entry.message
            else -> null
        } ?: return null
        return message.id
    }

    /**
     * Follows one touch at a time. When it starts on a message's row, it waits for that row to show pressed (lists
     * delay that a moment, in case the touch turns into a scroll), then presses the message's other rows. They're let
     * go with the touch, or as soon as the row stops showing pressed (the touch moved off, or the list scrolled).
     */
    private inner class Watcher : RecyclerView.OnItemTouchListener {
        private var touched: WeakReference<View>? = null
        private var touchedList: WeakReference<RecyclerView>? = null
        private var message = 0L

        /** Rows pressed for the touch, and the drawable given to those that have no highlight of their own. */
        private val pressed = ArrayList<Pair<WeakReference<View>, Drawable?>>()

        private val pressRest = Runnable { pressRest() }

        override fun onInterceptTouchEvent(list: RecyclerView, event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> start(list, event)
                MotionEvent.ACTION_MOVE -> if (pressed.isNotEmpty() && touched?.get()?.isPressed != true) release(0)
                MotionEvent.ACTION_UP -> release(ViewConfiguration.getPressedStateDuration().toLong())
                MotionEvent.ACTION_CANCEL -> release(0)
            }
            return false
        }

        override fun onTouchEvent(list: RecyclerView, event: MotionEvent) {}

        override fun onRequestDisallowInterceptTouchEvent(disallow: Boolean) {
            // A row's own scroller (a carousel, a code block) took the touch: the message isn't being pressed.
            if (disallow) release(0)
        }

        private fun start(list: RecyclerView, event: MotionEvent) {
            release(0)
            val row = list.findChildViewUnder(event.x, event.y) ?: return
            message = messageOf(list, row) ?: return
            touched = WeakReference(row)
            touchedList = WeakReference(list)
            handler.postDelayed(pressRest, ViewConfiguration.getTapTimeout().toLong() + PRESS_SLACK)
        }

        private fun pressRest() {
            val row = touched?.get() ?: return
            val list = touchedList?.get() ?: return
            // Not pressed: the touch landed on something of its own (an image, a link, a button), or it's a scroll.
            if (!row.isPressed) return
            var i = 0
            while (i < list.childCount) {
                val other = list.getChildAt(i++)
                if (messageOf(list, other) != message) continue
                pressed.add(WeakReference(other) to highlight(other))
                if (other !== row) other.isPressed = true
            }
        }

        /**
         * Rows with no highlight of their own (an embed, a sticker, the reactions) get the list's usual pressed look
         * for the touch. Returns the background to give back, or null when the row was left as it is.
         */
        private fun highlight(row: View): Drawable? {
            if (row.findViewById<View>(selectableId) != null || row.background?.isStateful == true) return null
            val look = pressedLook(row.context) ?: return null
            val old = row.background
            row.background = look
            return old ?: NONE
        }

        fun release(delay: Long) {
            handler.removeCallbacks(pressRest)
            touched = null
            touchedList = null
            if (pressed.isEmpty()) return
            val rows = ArrayList(pressed)
            pressed.clear()
            val unpress = Runnable {
                for ((ref, old) in rows) {
                    val row = ref.get() ?: continue
                    row.isPressed = false
                    if (old != null) {
                        // Given back after the highlight has faded, unless the row was bound again meanwhile.
                        val look = row.background
                        row.postDelayed({ if (row.background === look) row.background = if (old === NONE) null else old }, FADE_MS)
                    }
                }
            }
            if (delay > 0) handler.postDelayed(unpress, delay) else unpress.run()
        }
    }

    private fun pressedLook(context: Context): Drawable? {
        val value = TypedValue()
        val attr = Utils.getResId("selectableItemBackground", "attr").takeIf { it != 0 }
            ?: android.R.attr.selectableItemBackground
        if (!context.theme.resolveAttribute(attr, value, true) || value.resourceId == 0) return null
        return context.resources.getDrawable(value.resourceId, context.theme)
    }

    private companion object {
        /** After the list's own delay, so the touched row has had its chance to show pressed. */
        const val PRESS_SLACK = 20L

        /** How long a pressed highlight takes to fade out. */
        const val FADE_MS = 300L

        /** Stands for "no background" in [Watcher]'s list of rows to give back. */
        val NONE: Drawable = android.graphics.drawable.ColorDrawable(0)
    }
}
