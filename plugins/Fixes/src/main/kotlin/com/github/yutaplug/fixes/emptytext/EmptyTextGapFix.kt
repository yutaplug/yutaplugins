package com.github.yutaplug.fixes.emptytext

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Rect
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.discord.models.message.Message
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapter
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemMessage
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.discord.widgets.chat.list.entries.MessageEntry
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.compactmessages.CompactRow
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.forwardlook.ForwardLook
import de.robv.android.xposed.XC_MethodHook
import java.util.WeakHashMap

/**
 * A message with no text (only attachments, embeds, stickers, a poll or components) left an empty gap under its author's
 * name: Discord keeps an empty line of text for it, and the row is as tall as the avatar, so the attachment's own row
 * started below both. Like newer Discord, the empty line is hidden and the attachment's row is moved up to just under the name.
 *
 * The message row keeps its height (the avatar stays inside it, so nothing can cut it off); the list places the next
 * row over its lower part instead ([Overlap]), and taps there that don't land on the avatar go through to the
 * attachment ([PassThrough]).
 */
internal class EmptyTextGapFix :
    Fix(
        "EmptyTextGap",
        "No gap above attachments",
        "Removes the empty gap between the author's name and the attachment, embed, sticker, poll or bot message " +
            "layout when a message has no text.",
    ) {
    private val textId by lazy { Utils.getResId("chat_list_adapter_item_text", "id") }
    private val loadingId by lazy { Utils.getResId("chat_list_adapter_item_text_loading", "id") }
    private val avatarId by lazy { Utils.getResId("chat_list_adapter_item_text_avatar", "id") }
    private val headerId by lazy { Utils.getResId("chat_list_adapter_item_text_header", "id") }
    private val timestampId by lazy { Utils.getResId("chat_list_adapter_item_text_timestamp", "id") }
    private val spineId by lazy { Utils.getResId("chat_list_adapter_item_thread_embed_spine", "id") }

    /** How far the next row moves up, for each message row that has no text. An Int never refers to its row. */
    private val overlaps = WeakHashMap<View, Int>()

    /** Rows followed by a sticker, whose view leaves some room above its picture ([STICKER_PADDING_DP]). */
    private val beforeSticker = WeakHashMap<View, Boolean>()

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
    private val remeasure = Remeasure()

    override fun start(context: Context) {
        patcher.patch(
            WidgetChatListAdapterItemMessage::class.java,
            "onConfigure",
            arrayOf(Int::class.javaPrimitiveType!!, ChatListEntry::class.java),
            // After-hooks run lowest priority first: by now plugins have added their own text to a message without any,
            // like BetterMessageLogger's "(deleted)", which the attachment covered when this ran before it.
            object : XC_MethodHook(PRIORITY_HIGHEST - 1) {
                override fun afterHookedMethod(call: MethodHookParam) {
                    val entry = call.args[1] as? MessageEntry ?: return
                    val row = (call.thisObject as WidgetChatListAdapterItemMessage).itemView as? ViewGroup ?: return
                    try {
                        fit(row, entry.message)
                    } catch (e: Throwable) {
                        logger.error("Couldn't fit a message without text", e)
                    }
                }
            },
        )
    }

    override fun stop(context: Context) {
        for (list in ArrayList(lists.keys)) list.removeItemDecoration(decoration)
        lists.clear()
        for (row in ArrayList(touchable.keys)) {
            row.setOnTouchListener(null)
            row.removeOnLayoutChangeListener(remeasure)
            endHighlights(row, 0)
        }
        touchable.clear()
        overlaps.clear()
        beforeSticker.clear()
        overlap = 0
    }

    private fun fit(row: ViewGroup, message: Message) {
        // A forward in its newer look has its "Forwarded" line under the name.
        // A compact message has no big picture to leave a gap, and closes up by itself.
        val fits = !ForwardLook.applies(message) && CompactRow.of(row) == null
        val content = fits && followedByContent(message)
        val guess = if (content) overlapFor(row) else 0
        if (guess > 0 && onlyStickers(message)) beforeSticker[row] = true else beforeSticker.remove(row)
        val amount = if (guess > 0) guess + stickerPadding(row) else 0
        if (amount <= 0) {
            if (overlaps.remove(row) != null) {
                endHighlights(row, 0)
                placeNextRow(row)
            }
            return
        }
        val changed = overlaps.put(row, amount) != amount
        endHighlights(row, amount)
        if (touchable.put(row, true) == null) {
            row.setOnTouchListener(passThrough)
            row.addOnLayoutChangeListener(remeasure)
        }
        (row.parent as? RecyclerView)?.let { addTo(it) } ?: row.post { (row.parent as? RecyclerView)?.let { addTo(it) } }
        if (changed) placeNextRow(row)
    }

    /**
     * Has the list ask for [row]'s overlap again. It only does so by itself for rows it fills in, not when a plugin sets
     * up one that's on screen (BetterMessageLogger does when a message is deleted), and the old overlap stayed.
     */
    private fun placeNextRow(row: View) {
        val list = row.parent as? RecyclerView ?: return
        if (!list.isComputingLayout) list.invalidateItemDecorations()
    }

    /**
     * How far the next row can move up under this one, or 0 when the row shows something under the name. A first
     * guess, the same for most rows; [Remeasure] corrects it once the row is laid out (a long name and tag can push the
     * time onto a second line, and the attachment then covered it).
     */
    private fun overlapFor(row: ViewGroup): Int {
        hideEmptyText(row)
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
            overlap = measured(row, avatar, header)
        }
        return overlap
    }

    private fun measured(row: View, avatar: View, header: View): Int =
        Math.max(0, avatar.bottom - nameBottom(row, header) - ThemeUi.dp(row.context, 2))

    /**
     * Where the name's lines end in [row]: the header's bottom, or the time's when it sits lower. Other plugins can move
     * the time out of the header onto a line of its own under the name (UncappedTimestamps does when it wraps), and the
     * attachment then covered that line.
     */
    private fun nameBottom(row: View, header: View): Int {
        val time = row.findViewById<View>(timestampId)?.takeIf { it.visibility == View.VISIBLE } ?: return header.bottom
        return Math.max(header.bottom, bottomIn(row, time) ?: 0)
    }

    /** [view]'s bottom in [row]'s coordinates, or null when it isn't inside [row]. */
    private fun bottomIn(row: View, view: View): Int? {
        var bottom = view.bottom
        var parent = view.parent
        while (parent !== row) {
            val group = parent as? View ?: return null
            bottom += group.top
            parent = group.parent
        }
        return bottom
    }

    /**
     * The row's pressed, mention and gutter highlights reach its bottom, so they were drawn over the top of the
     * attachment below. They end where the attachment's row starts instead; its own highlights cover the rest.
     */
    private fun endHighlights(row: View, amount: Int) {
        for (id in highlightIds) {
            val view = row.findViewById<View>(id) ?: continue
            val params = view.layoutParams as? ViewGroup.MarginLayoutParams ?: continue
            if (params.bottomMargin != amount) {
                params.bottomMargin = amount
                view.layoutParams = params
            }
        }
    }

    private val highlightIds by lazy {
        intArrayOf(
            Utils.getResId("chat_list_adapter_item_selectable_background", "id"),
            Utils.getResId("chat_list_adapter_item_highlighted_bg", "id"),
            Utils.getResId("chat_list_adapter_item_gutter_bg", "id"),
        )
    }

    /**
     * Discord ends every message's text with a zero-width space, so its own "hide the text when it's empty" check never
     * hides it, and a message without text kept an empty line. Hidden here when the line shows nothing but that (and
     * not "(edited)", a deleted source's note, or anything another fix added).
     */
    private fun hideEmptyText(row: View) {
        // The message's content isn't checked: Discord leaves out a link that's the message's only embed (a GIF, an
        // image link), so such a message shows no text either.
        val text = row.findViewById<TextView>(textId) ?: return
        if (text.visibility != View.VISIBLE || !onlyInvisible(text.text)) return
        text.visibility = View.GONE
    }

    private fun shown(row: View, id: Int): Boolean = row.findViewById<View>(id)?.visibility == View.VISIBLE

    /**
     * Whether the message has rows of its own under this one for the gap to close up to: attachments, embeds, stickers,
     * a poll, or components (buttons, and bot message layouts, also the ones a forward carries).
     */
    private fun followedByContent(message: Message): Boolean =
        !message.attachments.isNullOrEmpty() || !message.embeds.isNullOrEmpty() ||
            !message.stickers.isNullOrEmpty() || !message.stickerItems.isNullOrEmpty() ||
            !message.components.isNullOrEmpty() || hasPoll(message)

    /** Whether a sticker is what comes right under the name: Discord puts it after everything else. */
    private fun onlyStickers(message: Message): Boolean =
        (!message.stickers.isNullOrEmpty() || !message.stickerItems.isNullOrEmpty()) &&
            message.attachments.isNullOrEmpty() && message.embeds.isNullOrEmpty() &&
            message.components.isNullOrEmpty() && !hasPoll(message)

    private fun stickerPadding(row: View): Int =
        if (beforeSticker.containsKey(row)) ThemeUi.dp(row.context, STICKER_PADDING_DP) else 0

    /** The poll Aliucord adds to Discord's messages and shows in a row of its own; null in an older Aliucord app. */
    private val pollField by lazy {
        try {
            Message::class.java.getDeclaredField("poll").apply { isAccessible = true }
        } catch (_: NoSuchFieldException) {
            null
        }
    }

    private fun hasPoll(message: Message): Boolean = pollField?.get(message) != null

    private fun addTo(list: RecyclerView) {
        if (lists.put(list, true) == null) list.addItemDecoration(decoration)
    }

    /**
     * Checks a row's overlap against its real layout: when its name takes another line (or less room than the first
     * guess), the overlap and highlights are corrected and the list lays its rows out again. Runs only when the row is
     * laid out, and does nothing for rows without an overlap or whose overlap is right.
     */
    private inner class Remeasure : View.OnLayoutChangeListener {
        override fun onLayoutChange(row: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, orr: Int, ob: Int) {
            val stored = overlaps[row] ?: return
            val avatar = row.findViewById<View>(avatarId) ?: return
            val header = row.findViewById<View>(headerId) ?: return
            val actual = measured(row, avatar, header) + stickerPadding(row)
            if (actual == stored) return
            overlaps[row] = actual
            row.post {
                if (overlaps[row] != actual) return@post
                endHighlights(row, actual)
                (row.parent as? RecyclerView)?.invalidateItemDecorations()
            }
        }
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
     *
     * This replaces the row's own touch listener, Discord's, which only closes the keyboard and the emoji tray when the
     * chat is tapped; that's done here too ([taps]).
     */
    private inner class PassThrough : View.OnTouchListener {
        /** The row of the touch [taps] is following (touches come one at a time), let go when it ends. */
        private var tapped: View? = null

        private val taps by lazy {
            GestureDetector(
                Utils.appContext,
                object : GestureDetector.SimpleOnGestureListener() {
                    override fun onSingleTapUp(event: MotionEvent): Boolean {
                        val adapter = (tapped?.parent as? RecyclerView)?.adapter as? WidgetChatListAdapter
                        adapter?.eventHandler?.onListClicked()
                        return false
                    }
                },
            )
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouch(row: View, event: MotionEvent): Boolean {
            tapped = row
            taps.onTouchEvent(event)
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                tapped = null
            }
            if (event.actionMasked != MotionEvent.ACTION_DOWN) return false
            val amount = overlaps[row] ?: return false
            if (event.y < row.height - amount) return false
            // The row below gets this touch, and this row never hears of it again.
            tapped = null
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

    companion object {
        /** The padding around the picture in Discord's `sticker_view`. */
        private const val STICKER_PADDING_DP = 4

        /** Whether a message's text shows nothing: Discord ends every one with an invisible character. */
        fun onlyInvisible(text: CharSequence?): Boolean {
            if (text == null) return true
            var i = 0
            while (i < text.length) {
                val c = text[i++]
                if (c != '​' && c != '﻿' && !Character.isWhitespace(c)) return false
            }
            return true
        }
    }
}
