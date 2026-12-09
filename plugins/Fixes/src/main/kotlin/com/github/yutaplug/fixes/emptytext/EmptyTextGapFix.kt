package com.github.yutaplug.fixes.emptytext

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Rect
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.models.message.Message
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemMessage
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.discord.widgets.chat.list.entries.MessageEntry
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.ThemeUi
import java.util.WeakHashMap

/**
 * A message with no text (only attachments, embeds or stickers) left an empty gap under its author's name: Discord
 * keeps an empty line of text for it, and the row is as tall as the avatar, so the attachment's own row started below
 * both. Like newer Discord, the empty line is hidden and the attachment's row is moved up to just under the name.
 *
 * The message row keeps its height (the avatar stays inside it, so nothing can cut it off); the list places the next
 * row over its lower part instead ([Overlap]), and taps there that don't land on the avatar go through to the
 * attachment ([PassThrough]).
 */
internal class EmptyTextGapFix :
    Fix(
        "EmptyTextGap",
        "No gap above attachments",
        "Removes the empty gap between the author's name and the attachment when a message has no text.",
    ) {
    private val textId by lazy { Utils.getResId("chat_list_adapter_item_text", "id") }
    private val loadingId by lazy { Utils.getResId("chat_list_adapter_item_text_loading", "id") }
    private val avatarId by lazy { Utils.getResId("chat_list_adapter_item_text_avatar", "id") }
    private val headerId by lazy { Utils.getResId("chat_list_adapter_item_text_header", "id") }
    private val spineId by lazy { Utils.getResId("chat_list_adapter_item_thread_embed_spine", "id") }

    /** How far the next row moves up, for each message row that has no text. An Int never refers to its row. */
    private val overlaps = WeakHashMap<View, Int>()

    /** Lists given [Overlap]. */
    private val lists = WeakHashMap<RecyclerView, Boolean>()

    /** Rows given [PassThrough]. */
    private val touchable = WeakHashMap<View, Boolean>()

    /**
     * From the bottom of the name to the bottom of the avatar: the same for every such row (a reply preview above moves
     * both), so it's measured once.
     */
    private var overlap = 0

    private val decoration = Overlap()
    private val passThrough = PassThrough()

    override fun start(context: Context) {
        patcher.patch(
            WidgetChatListAdapterItemMessage::class.java,
            "onConfigure",
            arrayOf(Int::class.javaPrimitiveType!!, ChatListEntry::class.java),
            Hook { call ->
                val entry = call.args[1] as? MessageEntry ?: return@Hook
                val row = (call.thisObject as WidgetChatListAdapterItemMessage).itemView as? ViewGroup ?: return@Hook
                try {
                    fit(row, entry.message)
                } catch (e: Throwable) {
                    logger.error("Couldn't fit a message without text", e)
                }
            },
        )
    }

    override fun stop(context: Context) {
        for (list in ArrayList(lists.keys)) list.removeItemDecoration(decoration)
        lists.clear()
        for (row in ArrayList(touchable.keys)) row.setOnTouchListener(null)
        touchable.clear()
        overlaps.clear()
        overlap = 0
    }

    private fun fit(row: ViewGroup, message: Message) {
        val amount = if (followedByContent(message)) overlapFor(row, message) else 0
        if (amount <= 0) {
            overlaps.remove(row)
            return
        }
        overlaps[row] = amount
        if (touchable.put(row, true) == null) row.setOnTouchListener(passThrough)
        (row.parent as? RecyclerView)?.let { addTo(it) } ?: row.post { (row.parent as? RecyclerView)?.let { addTo(it) } }
    }

    /** How far the next row can move up under this one, or 0 when the row shows something under the name. */
    private fun overlapFor(row: ViewGroup, message: Message): Int {
        hideEmptyText(row, message)
        val avatar = row.findViewById<View>(avatarId) ?: return 0
        val header = row.findViewById<View>(headerId) ?: return 0
        if (avatar.visibility != View.VISIBLE || shown(row, textId) || shown(row, loadingId) || shown(row, spineId)) return 0
        if (overlap <= 0) {
            // Laid out once at its natural size to find where the name and the avatar end.
            val width = (row.parent as? View)?.width?.takeIf { it > 0 } ?: row.resources.displayMetrics.widthPixels
            row.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            )
            row.layout(0, 0, row.measuredWidth, row.measuredHeight)
            overlap = avatar.bottom - header.bottom - ThemeUi.dp(row.context, 2)
        }
        return overlap
    }

    /**
     * Discord ends every message's text with a zero-width space, so its own "hide the text when it's empty" check never
     * hides it, and a message without text kept an empty line. Hidden here when the message has no text and the line
     * shows nothing but that (and not "(edited)", a deleted source's note, or anything another fix added).
     */
    private fun hideEmptyText(row: View, message: Message) {
        val content = message.content
        if (content != null && content.trim().isNotEmpty()) return
        val text = row.findViewById<TextView>(textId) ?: return
        if (text.visibility != View.VISIBLE || !onlyInvisible(text.text)) return
        text.visibility = View.GONE
    }

    private fun onlyInvisible(text: CharSequence?): Boolean {
        if (text == null) return true
        var i = 0
        while (i < text.length) {
            val c = text[i++]
            if (c != '​' && c != '﻿' && !Character.isWhitespace(c)) return false
        }
        return true
    }

    private fun shown(row: View, id: Int): Boolean = row.findViewById<View>(id)?.visibility == View.VISIBLE

    private fun followedByContent(message: Message): Boolean =
        !message.attachments.isNullOrEmpty() || !message.embeds.isNullOrEmpty() ||
            !message.stickers.isNullOrEmpty() || !message.stickerItems.isNullOrEmpty()

    private fun addTo(list: RecyclerView) {
        if (lists.put(list, true) == null) list.addItemDecoration(decoration)
    }

    /** Ends a message row without text early, so the list puts the next row (its attachment) under the name. */
    private inner class Overlap : RecyclerView.ItemDecoration() {
        override fun getItemOffsets(outRect: Rect, view: View, parent: RecyclerView, state: RecyclerView.State) {
            outRect.set(0, 0, 0, -(overlaps[view] ?: 0))
        }
    }

    /**
     * The message row is drawn over the attachment's row where they overlap, so it would take taps meant for the
     * attachment. A touch there that no part of the row took (the avatar takes its own) is refused, and the list gives
     * it to the row below.
     */
    private inner class PassThrough : View.OnTouchListener {
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouch(row: View, event: MotionEvent): Boolean {
            if (event.actionMasked != MotionEvent.ACTION_DOWN) return false
            val amount = overlaps[row] ?: return false
            if (event.y < row.height - amount) return false
            // Not clickable for this one touch, so the row turns it down; clickable again right after.
            val click = row.isClickable
            val longClick = row.isLongClickable
            row.isClickable = false
            row.isLongClickable = false
            row.post {
                row.isClickable = click
                row.isLongClickable = longClick
            }
            return false
        }
    }
}
