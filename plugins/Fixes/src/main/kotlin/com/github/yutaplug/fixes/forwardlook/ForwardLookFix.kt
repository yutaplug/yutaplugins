package com.github.yutaplug.fixes.forwardlook

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ReplacementSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.models.message.Message
import com.discord.models.user.CoreUser
import com.discord.utilities.user.UserUtils
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapter
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemAttachment
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemEmbed
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemMessage
import com.discord.widgets.chat.list.entries.AttachmentEntry
import com.discord.widgets.chat.list.entries.BotUiComponentEntry
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.discord.widgets.chat.list.entries.EmbedEntry
import com.discord.widgets.chat.list.entries.GameInviteEntry
import com.discord.widgets.chat.list.entries.GiftEntry
import com.discord.widgets.chat.list.entries.GuildTemplateEntry
import com.discord.widgets.chat.list.entries.InviteEntry
import com.discord.widgets.chat.list.entries.MessageEntry
import com.discord.widgets.chat.list.entries.SpotifyListenTogetherEntry
import com.discord.widgets.chat.list.entries.StageInviteEntry
import com.discord.widgets.chat.list.entries.StickerEntry
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.forward.ForwardFix
import com.github.yutaplug.fixes.emptytext.EmptyTextGapFix
import com.lytefast.flexinput.R
import java.lang.reflect.Field
import java.util.WeakHashMap

/**
 * Forwarded messages like in newer Discord: a "Forwarded" line and a bar beside everything that was forwarded, instead
 * of Aliucord's FORWARDED tag next to the name.
 *
 * A message is several rows of the chat's list. The one with the name gets the line and moves only its text; every
 * other row of the forward is moved whole, by the list ([Bars]), which also draws the bar behind them.
 */
internal class ForwardLookFix :
    Fix(
        "forwardLook",
        "Newer forwarded messages",
        "Shows forwarded messages like newer Discord: a \"Forwarded\" line and a bar beside what was forwarded, " +
            "instead of the FORWARDED tag next to the name.",
    ) {
    private val textId by lazy { Utils.getResId("chat_list_adapter_item_text", "id") }
    private val headerId by lazy { Utils.getResId("chat_list_adapter_item_text_header", "id") }
    private val tagId by lazy { Utils.getResId("chat_list_adapter_item_text_tag", "id") }
    private val guidelineId by lazy { Utils.getResId("uikit_guideline_chat", "dimen") }
    private val labelId = View.generateViewId()

    /** Message rows changed for a forward, with the margin their text had. */
    private val textMargins = WeakHashMap<View, Int>()

    /** Rows that belong to a forward, with its message's id. */
    private val forwards = WeakHashMap<View, Long>()

    /** Lists given [bars]. */
    private val lists = WeakHashMap<RecyclerView, Boolean>()
    private val bars = Bars()

    private val attachmentWidths = ImageWidths(WidgetChatListAdapterItemAttachment::class.java, "maxAttachmentImageWidth")
    private val embedWidths = ImageWidths(WidgetChatListAdapterItemEmbed::class.java, "maxEmbedImageWidth")

    /** Aliucord's row that says where a forward is from. */
    private val sourceEntry = try {
        Class.forName("com.aliucord.coreplugins.forwardedmessages.ForwardSourceChatEntry")
    } catch (_: ClassNotFoundException) {
        null
    }

    override fun start(context: Context) {
        ForwardLook.isOn = true
        val configure = arrayOf<Class<*>>(Integer.TYPE, ChatListEntry::class.java)
        patcher.patch(
            WidgetChatListAdapterItemMessage::class.java.getDeclaredMethod("onConfigure", *configure),
            Hook { call ->
                val entry = call.args[1] as? MessageEntry ?: return@Hook
                val holder = call.thisObject as WidgetChatListAdapterItemMessage
                try {
                    watch((holder.adapter as WidgetChatListAdapter).recycler)
                    val row = holder.itemView as? ConstraintLayout ?: return@Hook
                    if (ForwardLook.isForward(entry.message)) {
                        showForward(row, entry)
                    } else if (textMargins.isNotEmpty()) {
                        undo(row)
                    }
                } catch (e: Throwable) {
                    logger.error("Couldn't show a forwarded message", e)
                }
            },
        )
        patcher.patch(
            WidgetChatListAdapterItemAttachment::class.java.getDeclaredMethod("onConfigure", *configure),
            PreHook { call ->
                val entry = call.args[1] as? AttachmentEntry ?: return@PreHook
                attachmentWidths.fit(call.thisObject, entry.message)
            },
        )
        patcher.patch(
            WidgetChatListAdapterItemEmbed::class.java.getDeclaredMethod("onConfigure", *configure),
            PreHook { call ->
                val entry = call.args[1] as? EmbedEntry ?: return@PreHook
                embedWidths.fit(call.thisObject, entry.message)
            },
        )
    }

    override fun stop(context: Context) {
        ForwardLook.isOn = false
        for (list in ArrayList(lists.keys)) list.removeItemDecoration(bars)
        lists.clear()
        for (row in ArrayList(textMargins.keys)) undo(row as ConstraintLayout)
        textMargins.clear()
        forwards.clear()
        attachmentWidths.undoAll()
        embedWidths.undoAll()
    }

    private fun watch(list: RecyclerView) {
        if (lists.put(list, true) != null) return
        // Posted: a list being laid out can't be given a decoration.
        list.post { if (ForwardLook.isOn) list.addItemDecoration(bars) }
    }

    // region the message's row

    private fun showForward(row: ConstraintLayout, entry: MessageEntry) {
        val text = row.findViewById<TextView>(textId) ?: return
        if (text.parent !== row) return
        val hasName = row.findViewById<View>(headerId) != null
        row.findViewById<TextView>(tagId)?.let { showOwnTag(it, entry) }

        if (textMargins[row] == null) {
            val params = text.layoutParams as ConstraintLayout.LayoutParams
            textMargins[row] = params.marginStart
            val label = row.findViewById<View>(labelId) ?: makeLabel(row, hasName)
            label.visibility = View.VISIBLE
            params.marginStart += ForwardLook.width(row.context)
            params.topToTop = UNSET
            params.topToBottom = labelId
            text.layoutParams = params
        }
        // Discord ends texts with an invisible character, so it keeps an empty line when there's no text.
        if (text.visibility == View.VISIBLE && EmptyTextGapFix.onlyInvisible(text.text)) text.visibility = View.GONE
    }

    private fun undo(row: ConstraintLayout) {
        val margin = textMargins.remove(row) ?: return
        row.findViewById<View>(labelId)?.visibility = View.GONE
        val text = row.findViewById<View>(textId) ?: return
        val params = text.layoutParams as? ConstraintLayout.LayoutParams ?: return
        params.marginStart = margin
        if (row.findViewById<View>(headerId) != null) {
            params.topToBottom = headerId
        } else {
            params.topToBottom = UNSET
            params.topToTop = ConstraintLayout.LayoutParams.PARENT_ID
        }
        text.layoutParams = params
    }

    private fun makeLabel(row: ConstraintLayout, hasName: Boolean): View {
        val context = row.context
        val color = ThemeUi.color(context, "colorTextMuted", FALLBACK_COLOR)
        val label = TextView(context, null, 0, R.i.UiKit_TextView_Semibold)
        label.id = labelId
        // Discord's font has no italic, so Android slants it, and the top of the last letter reaches past the measured
        // text, where TextView clips (padding doesn't help: it clips inside it). An invisible piece at the end widens it.
        label.text = SpannableString("Forwarded.").apply {
            setSpan(Gap(ThemeUi.dp(context, 4)), length - 1, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        label.setTextColor(color)
        // Newer Discord's: body-sm/semibold (14px, weight 600), italic, muted, a 16px arrow 4px from the text.
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        label.setTypeface(label.typeface, Typeface.ITALIC)
        label.gravity = Gravity.CENTER_VERTICAL
        label.setSingleLine()
        val size = ThemeUi.dp(context, 16)
        // The forward arrow of the message menu's Forward row: the reply arrow turned the other way, like newer Discord.
        val reply = Utils.getResId("ic_reply_24dp", "drawable")
        val arrow = if (reply == 0) null else ContextCompat.getDrawable(context, reply)?.mutate()
        arrow?.let {
            it.setTint(color)
            val icon = ForwardFix.Mirrored(it)
            icon.setBounds(0, 0, size, size)
            label.setCompoundDrawablesRelative(icon, null, null, null)
            label.compoundDrawablePadding = ThemeUi.dp(context, 4)
        }

        val params = ConstraintLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        params.startToStart = ConstraintLayout.LayoutParams.PARENT_ID
        params.marginStart = context.resources.getDimensionPixelSize(guidelineId) + ForwardLook.width(context)
        if (hasName) {
            params.topToBottom = headerId
            params.topMargin = ThemeUi.dp(context, 4)
        } else {
            params.topToTop = ConstraintLayout.LayoutParams.PARENT_ID
            // Keeps the bars of two forwards in a row apart.
            params.topMargin = ThemeUi.dp(context, 11)
        }
        row.addView(label, params)
        return label
    }

    /** The tag the name has without the forward: Discord's own rules for bots, the system and a forum post's author. */
    private fun showOwnTag(tag: TextView, entry: MessageEntry) {
        val author = entry.message.author?.let { CoreUser(it) }
        val name = when {
            author == null -> null
            author.isSystemUser -> "system_dm_tag_system"
            entry.isGuildForumPostAuthor -> "bot_tag_forum_original_poster"
            author.isBot -> "bot_tag_bot"
            else -> null
        }
        if (author == null || name == null) {
            tag.visibility = View.GONE
            return
        }
        tag.visibility = View.VISIBLE
        tag.setText(Utils.getResId(name, "string"))
        val verified = if (UserUtils.INSTANCE.isVerifiedBot(author)) Utils.getResId("ic_verified_10dp", "drawable") else 0
        tag.setCompoundDrawablesWithIntrinsicBounds(verified, 0, 0, 0)
    }

    // endregion

    // region the list

    /** The id of the forward [position]'s row is part of, or null. Reactions and threads aren't part of one. */
    private fun forwardAt(adapter: WidgetChatListAdapter, position: Int): Long? {
        val message: Message = when (val entry = adapter.getItem(position)) {
            is MessageEntry -> entry.message
            is AttachmentEntry -> entry.message
            is EmbedEntry -> entry.message
            is StickerEntry -> entry.message
            is BotUiComponentEntry -> entry.message
            is InviteEntry -> return forwardNear(adapter, position, entry.messageId)
            is GiftEntry -> return forwardNear(adapter, position, entry.messageId)
            is GuildTemplateEntry -> return forwardNear(adapter, position, entry.messageId)
            is GameInviteEntry -> return forwardNear(adapter, position, entry.messageId)
            is StageInviteEntry -> return forwardNear(adapter, position, entry.messageId)
            is SpotifyListenTogetherEntry -> return forwardNear(adapter, position, entry.messageId)
            else -> {
                // Its key is its type and the message's id.
                if (entry == null || entry.javaClass !== sourceEntry) return null
                return entry.key.substringAfter('-').toLongOrNull()
            }
        }
        return if (ForwardLook.isForward(message)) message.id else null
    }

    /** For rows that only know their message's id: looks for the message's own row, a few rows up or down. */
    private fun forwardNear(adapter: WidgetChatListAdapter, position: Int, id: Long): Long? {
        var distance = 1
        while (distance <= MAX_ROWS) {
            val above = messageAt(adapter, position + distance)
            if (above?.id == id) return if (ForwardLook.isForward(above)) id else null
            val below = messageAt(adapter, position - distance)
            if (below?.id == id) return if (ForwardLook.isForward(below)) id else null
            distance++
        }
        return null
    }

    private fun messageAt(adapter: WidgetChatListAdapter, position: Int): Message? {
        if (position < 0 || position >= adapter.itemCount) return null
        return (adapter.getItem(position) as? MessageEntry)?.message
    }

    private inner class Bars : RecyclerView.ItemDecoration() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val bar = RectF()

        /** Asked once each time a row is filled, so what the row shows is remembered here for drawing. */
        override fun getItemOffsets(outRect: Rect, view: View, parent: RecyclerView, state: RecyclerView.State) {
            outRect.set(0, 0, 0, 0)
            val adapter = parent.adapter as? WidgetChatListAdapter ?: return
            val position = parent.getChildAdapterPosition(view)
            // A row on its way out has no position any more, and stays as it was.
            if (position >= 0 && position < adapter.itemCount) {
                val id = forwardAt(adapter, position)
                if (id == null) forwards.remove(view) else forwards[view] = id
            }
            // The message's own row moves its text itself, its picture and name stay.
            if (forwards[view] == null || textMargins[view] != null) return
            val indent = ForwardLook.width(view.context)
            if (view.layoutDirection == View.LAYOUT_DIRECTION_RTL) outRect.right = indent else outRect.left = indent
        }

        override fun onDraw(canvas: Canvas, parent: RecyclerView, state: RecyclerView.State) {
            if (forwards.isEmpty()) return
            var i = 0
            while (i < parent.childCount) {
                val id = forwards[parent.getChildAt(i)]
                if (id != null && !drawnBefore(parent, i, id)) draw(canvas, parent, i, id)
                i++
            }
        }

        private fun drawnBefore(parent: RecyclerView, index: Int, id: Long): Boolean {
            var i = 0
            while (i < index) if (forwards[parent.getChildAt(i++)] == id) return true
            return false
        }

        /** One bar beside all of the forward's rows on screen, which are in the list from [first] on. */
        private fun draw(canvas: Canvas, parent: RecyclerView, first: Int, id: Long) {
            var top = Float.MAX_VALUE
            var bottom = -Float.MAX_VALUE
            var shift = 0f
            var i = first
            while (i < parent.childCount) {
                val row = parent.getChildAt(i++)
                if (forwards[row] != id) continue
                var start = row.top + row.translationY
                if (textMargins[row] != null) row.findViewById<View>(labelId)?.let { start += it.top }
                top = Math.min(top, start)
                bottom = Math.max(bottom, row.bottom + row.translationY)
                // Swipe to reply moves the whole message.
                shift = row.translationX
            }
            val context = parent.context
            bottom -= ThemeUi.dp(context, 2)
            if (bottom <= top) return
            val width = ThemeUi.dp(context, 4).toFloat()
            val margin = context.resources.getDimensionPixelSize(guidelineId)
            val left = if (parent.layoutDirection == View.LAYOUT_DIRECTION_RTL) parent.width - margin - width else margin.toFloat()
            bar.set(left + shift, top, left + shift + width, bottom)
            paint.color = ThemeUi.color(context, "colorBackgroundAccent", FALLBACK_COLOR)
            canvas.drawRoundRect(bar, width / 2, width / 2, paint)
        }
    }

    // endregion

    /**
     * Discord works out how wide an image can be once for each row it makes. A row showing a forward gets less, and its
     * own back when it's reused for another message.
     */
    private inner class ImageWidths(type: Class<*>, name: String) {
        private val field: Field = type.getDeclaredField(name).apply { isAccessible = true }

        /** Rows made narrower, with their own width. */
        private val changed = WeakHashMap<Any, Int>()

        fun fit(holder: Any, message: Message) {
            try {
                if (ForwardLook.isForward(message)) {
                    if (changed[holder] != null) return
                    val own = field.getInt(holder)
                    changed[holder] = own
                    field.setInt(holder, own - ForwardLook.width((holder as RecyclerView.ViewHolder).itemView.context))
                } else if (changed.isNotEmpty()) {
                    changed.remove(holder)?.let { field.setInt(holder, it) }
                }
            } catch (e: Throwable) {
                logger.error("Couldn't fit a forward's image", e)
            }
        }

        fun undoAll() {
            for (holder in ArrayList(changed.keys)) changed[holder]?.let { field.setInt(holder, it) }
            changed.clear()
        }
    }

    private companion object {
        const val UNSET = ConstraintLayout.LayoutParams.UNSET
        const val FALLBACK_COLOR = 0xFF72767D.toInt()

        /** How far a row can be from its message's own row. */
        const val MAX_ROWS = 20
    }
}

/** Empty room of [width] pixels in place of its character, which isn't a space, so it's always measured. */
private class Gap(private val width: Int) : ReplacementSpan() {
    override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?) = width

    override fun draw(
        canvas: Canvas,
        text: CharSequence?,
        start: Int,
        end: Int,
        x: Float,
        top: Int,
        y: Int,
        bottom: Int,
        paint: Paint,
    ) {
        // Nothing: it's only room.
    }
}
