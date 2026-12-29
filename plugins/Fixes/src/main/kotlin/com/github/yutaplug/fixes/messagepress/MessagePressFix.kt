package com.github.yutaplug.fixes.messagepress

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.RippleDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import androidx.core.content.ContextCompat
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
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.mediagroups.MediaGrid
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/**
 * 126.21 draws a message as several rows of the chat list (its name and text, then a row per attachment, embed,
 * sticker, button row and the reactions) and highlights them one by one, if at all. Like newer Discord, this highlights
 * the whole message, in four cases with an option each:
 * - Pressing it ([PRESSES], here): one highlight, drawn by the list behind every row of the message ([Highlight]),
 *   while the touched row's own ripples are held back so nothing plays on top of it. A tap too short to show as pressed
 *   flashes it when it ends, and touching an embed's or attachment's own parts (its title, its image) counts too; links
 *   in text, buttons and reactions keep their own feedback.
 * - Jumping to it, like by tapping a reply ([JUMPS], [JumpHighlight]).
 * - Replying to it, for as long as you are ([REPLYING], [ReplyingHighlight]).
 * - Being mentioned by it: Discord's own highlight, in the rows it leaves out ([MENTIONS], [MentionedRows]).
 *
 * For presses it only watches the touches the chat list already gets (one [RecyclerView.OnItemTouchListener] per list,
 * which never takes a touch), and does its work on a touch's start and end. Drawing does nothing while nothing is
 * pressed.
 */
internal class MessagePressFix :
    Fix(
        "WholeMessagePress",
        "Highlighting",
        "Highlights all of a message at once, with its images and embeds, instead of only a part of it: when you press it, " +
            "when you tap a reply to it, while you're replying to it, and when it mentions you. Pick which in its options.",
    ) {
    private val lists = WeakHashMap<RecyclerView, Boolean>()
    private val watcher = Watcher()
    private val handler = Handler(Looper.getMainLooper())

    private val highlight = Highlight()
    private var jumps: JumpHighlight? = null
    private var replying: ReplyingHighlight? = null
    private var mentions: MentionedRows? = null
    private var presses = false

    override val fixOptions get() = listOf(PRESSES, JUMPS, REPLYING, MENTIONS)

    private val selectableId by lazy { Utils.getResId("chat_list_adapter_item_selectable_background", "id") }

    /** Discord's parts of embed and attachment rows that take presses themselves. */
    private val partIds by lazy { ids(PARTS) }

    /** Those of them with a ripple of their own. */
    private val rippleIds by lazy { ids(RIPPLES) }

    private fun ids(names: Array<String>): IntArray {
        val ids = IntArray(names.size)
        var i = 0
        while (i < ids.size) {
            ids[i] = Utils.getResId(names[i], "id")
            i++
        }
        return ids
    }

    override fun start(context: Context) {
        presses = isOptionOn(PRESSES)
        if (isOptionOn(JUMPS)) jumps = JumpHighlight(patcher).also { it.start() }
        if (isOptionOn(REPLYING)) replying = ReplyingHighlight(patcher).also { it.start() }
        if (isOptionOn(MENTIONS)) mentions = MentionedRows()
        if (!presses && replying == null && mentions == null) return
        patcher.patch(
            WidgetChatListAdapterItemMessage::class.java,
            "onConfigure",
            arrayOf(Int::class.javaPrimitiveType!!, ChatListEntry::class.java),
            Hook { call ->
                val row = (call.thisObject as WidgetChatListAdapterItemMessage).itemView
                val list = row.parent as? RecyclerView
                if (list != null && lists.containsKey(list)) return@Hook
                // Posted: a list being laid out can't be given a decoration.
                row.post { (row.parent as? RecyclerView)?.let { watch(it) } }
            },
        )
    }

    override fun stop(context: Context) {
        jumps?.stop()
        jumps = null
        replying?.stop()
        replying = null
        mentions?.stop()
        mentions = null
        handler.removeCallbacksAndMessages(null)
        watcher.reset()
        for (list in ArrayList(lists.keys)) {
            list.removeOnItemTouchListener(watcher)
            list.removeItemDecoration(highlight)
        }
        lists.clear()
    }

    private fun watch(list: RecyclerView) {
        if (lists.put(list, true) != null) return
        mentions?.watch(list)
        replying?.watch(list)
        if (!presses) return
        list.addOnItemTouchListener(watcher)
        list.addItemDecoration(highlight)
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

    /** Follows one touch at a time: what it presses decides whether its message lights up, and for how long. */
    private inner class Watcher : RecyclerView.OnItemTouchListener {
        private var row: WeakReference<View>? = null
        private var list: WeakReference<RecyclerView>? = null
        private var message = 0L
        private var lit = false

        /** The touched row's own ripples, taken off for the touch, by the view they go back to. */
        private val ripples = ArrayList<Pair<WeakReference<View>, Drawable>>()

        private val light = Runnable { light() }
        private val fade = Runnable { highlight.fade() }
        private val giveBack = Runnable { giveBack() }

        /** After a short tap, once the row has been given the touch's end and shows pressed for a moment. */
        private val flash = Runnable {
            if (light()) handler.postDelayed(fade, ViewConfiguration.getPressedStateDuration().toLong())
            forget()
        }

        override fun onInterceptTouchEvent(list: RecyclerView, event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> start(list, event)
                // The touch moved off, or became a scroll.
                MotionEvent.ACTION_MOVE -> if (lit && row?.get()?.let { isPressed(it) } != true) end()
                MotionEvent.ACTION_UP -> {
                    handler.removeCallbacks(light)
                    if (lit || row == null) {
                        end()
                    } else {
                        handler.post(flash)
                        handler.postDelayed(giveBack, RIPPLE_MS)
                    }
                }
                MotionEvent.ACTION_CANCEL -> end()
            }
            return false
        }

        override fun onTouchEvent(list: RecyclerView, event: MotionEvent) {}

        override fun onRequestDisallowInterceptTouchEvent(disallow: Boolean) {
            // A row's own scroller (a carousel, a code block) took the touch: the message isn't being pressed.
            if (disallow) end()
        }

        private fun start(on: RecyclerView, event: MotionEvent) {
            reset()
            val touched = on.findChildViewUnder(event.x, event.y) ?: return
            message = messageOf(on, touched) ?: return
            row = WeakReference(touched)
            list = WeakReference(on)
            holdBack(touched)
            if (selectableId != 0) touched.findViewById<View>(selectableId)?.let { holdBack(it) }
            for (id in rippleIds) if (id != 0) touched.findViewById<View>(id)?.let { holdBack(it) }
            // Lists delay showing a press a moment, in case the touch turns into a scroll.
            handler.postDelayed(light, ViewConfiguration.getTapTimeout().toLong() + PRESS_SLACK)
        }

        /** An empty color of the same (no) size and padding, so swapping it asks for no layout. */
        private fun holdBack(view: View) {
            val own = view.background as? RippleDrawable ?: return
            ripples.add(WeakReference(view) to own)
            view.background = ColorDrawable(Color.TRANSPARENT)
        }

        private fun giveBack() {
            for ((ref, own) in ripples) {
                val view = ref.get() ?: continue
                // Unless the row was given another background meanwhile.
                if ((view.background as? ColorDrawable)?.color == Color.TRANSPARENT) view.background = own
            }
            ripples.clear()
        }

        /** Lights the message up if the touch is pressing it, rather than a link or button of its own, or scrolling. */
        private fun light(): Boolean {
            val row = row?.get() ?: return false
            val list = list?.get() ?: return false
            if (!isPressed(row)) return false
            lit = true
            highlight.show(list, message)
            return true
        }

        private fun isPressed(row: View): Boolean {
            if (row.isPressed) return true
            for (id in partIds) if (id != 0 && row.findViewById<View>(id)?.isPressed == true) return true
            // Media groups' images.
            val grid = row.findViewWithTag<View>(MediaGrid.TAG) as? ViewGroup ?: return false
            var i = 0
            while (i < grid.childCount) if (grid.getChildAt(i++).isPressed) return true
            return false
        }

        /** The touch is over (or isn't a press): the highlight fades, and the ripples come back once it can't show one. */
        private fun end() {
            handler.removeCallbacks(light)
            if (lit) highlight.fade()
            forget()
            if (ripples.isNotEmpty()) {
                handler.removeCallbacks(giveBack)
                handler.postDelayed(giveBack, RIPPLE_MS)
            }
        }

        private fun forget() {
            row = null
            list = null
            lit = false
        }

        /** Drops everything left of the last touch at once. */
        fun reset() {
            handler.removeCallbacks(light)
            handler.removeCallbacks(flash)
            handler.removeCallbacks(fade)
            handler.removeCallbacks(giveBack)
            forget()
            giveBack()
            highlight.clear()
        }
    }

    /** The pressed message's highlight: one block behind all of its rows on screen. */
    private inner class Highlight : RecyclerView.ItemDecoration() {
        private var list: WeakReference<RecyclerView>? = null
        private var message = 0L
        private var color = 0
        private var fadeStart = 0L
        private val paint = Paint()

        fun show(on: RecyclerView, id: Long) {
            list = WeakReference(on)
            message = id
            color = pressedColor(on.context)
            fadeStart = 0L
            on.invalidate()
        }

        fun fade() {
            if (message == 0L || fadeStart != 0L) return
            fadeStart = SystemClock.uptimeMillis()
            list?.get()?.invalidate()
        }

        fun clear() {
            if (message == 0L) return
            message = 0L
            list?.get()?.invalidate()
            list = null
        }

        override fun onDraw(canvas: Canvas, parent: RecyclerView, state: RecyclerView.State) {
            if (message == 0L || list?.get() !== parent) return
            var left = 1f
            if (fadeStart != 0L) {
                left = 1f - (SystemClock.uptimeMillis() - fadeStart) / FADE_MS
                if (left <= 0f) {
                    message = 0L
                    list = null
                    return
                }
            }
            var top = Float.MAX_VALUE
            var bottom = -Float.MAX_VALUE
            var i = 0
            while (i < parent.childCount) {
                val row = parent.getChildAt(i++)
                if (messageOf(parent, row) != message) continue
                top = Math.min(top, row.top + row.translationY)
                bottom = Math.max(bottom, row.bottom + row.translationY)
            }
            if (bottom > top) {
                paint.color = color
                paint.alpha = Math.round((color ushr 24) * left)
                canvas.drawRect(0f, top, parent.width.toFloat(), bottom, paint)
            }
            if (fadeStart != 0L) parent.postInvalidateOnAnimation()
        }
    }

    /** The color Android's ripples have in this theme, so the highlight is as strong as the rows' own was. */
    private fun pressedColor(context: Context): Int {
        val value = TypedValue()
        if (!context.theme.resolveAttribute(android.R.attr.colorControlHighlight, value, true)) return FALLBACK
        if (value.type >= TypedValue.TYPE_FIRST_COLOR_INT && value.type <= TypedValue.TYPE_LAST_COLOR_INT) return value.data
        if (value.resourceId == 0) return FALLBACK
        return try {
            ContextCompat.getColor(context, value.resourceId)
        } catch (_: Throwable) {
            FALLBACK
        }
    }

    private companion object {
        val PRESSES = FixOption(
            "highlightPresses",
            "Whole message when pressed",
            "Pressing a message lights up all of it, instead of only the part you touched.",
            true,
        )
        val JUMPS = FixOption(
            "highlightJumps",
            "Whole message when you tap a reply",
            "Jumping to a message, from a reply, a link, pins or search, highlights all of it, instead of only its text.",
            true,
        )
        val REPLYING = FixOption(
            "highlightReplying",
            "Message you're replying to",
            "The message you're replying to stays highlighted until you send the reply or cancel it.",
            true,
        )
        val MENTIONS = FixOption(
            "highlightMentions",
            "Whole message when you're mentioned",
            "The yellow highlight of a message that mentions you covers its server invites, stickers and gifts too.",
            true,
        )

        /** After the list's own delay, so the touched row has had its chance to show pressed. */
        const val PRESS_SLACK = 20L

        /** How long the highlight takes to fade out. */
        const val FADE_MS = 200f

        /** How long after a touch a row can still show pressed and play its ripple. */
        const val RIPPLE_MS = 300L

        /** Android's own ripple color on dark themes. */
        const val FALLBACK = 0x33ffffff

        val PARTS = arrayOf(
            "chat_list_item_attachment_inline_media",
            "chat_list_item_attachment_card",
            "chat_list_item_embed_container_card",
            "chat_list_item_embed_provider",
            "chat_list_item_embed_author_text",
            "chat_list_item_embed_title",
            "chat_list_item_embed_description",
            "chat_list_item_embed_image_thumbnail",
            "chat_list_item_embed_image",
            "embed_inline_media",
        )
        val RIPPLES = arrayOf(
            "chat_list_item_embed_provider",
            "chat_list_item_embed_title",
            "chat_list_item_embed_description",
        )
    }
}
