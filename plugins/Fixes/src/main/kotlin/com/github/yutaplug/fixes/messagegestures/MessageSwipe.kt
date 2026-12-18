package com.github.yutaplug.fixes.messagegestures

import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.discord.models.message.Message
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapter
import com.discord.widgets.chat.list.entries.GameInviteEntry
import com.discord.widgets.chat.list.entries.GiftEntry
import com.discord.widgets.chat.list.entries.GuildTemplateEntry
import com.discord.widgets.chat.list.entries.InviteEntry
import com.discord.widgets.chat.list.entries.SpotifyListenTogetherEntry
import com.discord.widgets.chat.list.entries.StageInviteEntry
import com.github.yutaplug.fixes.ThemeUi

/**
 * The swipe on one chat list. A finger put down on a message that can be replied to or edited keeps Discord's side
 * panels from taking the gesture until it's clear which way it goes: left (the swipe) is kept, while up, down or
 * right is handed back, so scrolling and swiping right to the channels work as before. During the swipe the
 * message's rows slide left with the reply icon showing beside them; letting go past [trigger] replies. On your own
 * message, swiping on past [editTrigger] turns it into the edit icon, and letting go there edits; with
 * [instantEdit] (or when it can't be replied to), [trigger] already edits it.
 *
 * Not while a side panel is open: then the chat itself has slid aside, and a tap on it should close the panel.
 */
internal class MessageSwipe(
    private val list: RecyclerView,
    private val instantEdit: () -> Boolean,
    /** Only your own messages can be swiped; others' are left to scrolling and the side panels. */
    private val ownOnly: () -> Boolean,
) : RecyclerView.ItemDecoration(), RecyclerView.OnItemTouchListener {
    private val context = list.context
    private val slop = ThemeUi.dp(context, 6).toFloat()
    private val trigger = ThemeUi.dp(context, 64).toFloat()
    private val editTrigger = ThemeUi.dp(context, 136).toFloat()
    private val shortFarthest = ThemeUi.dp(context, 96).toFloat()
    private val longFarthest = ThemeUi.dp(context, 168).toFloat()
    private var farthest = shortFarthest
    private val iconSize = ThemeUi.dp(context, 24)

    private val replyIcon = icon("ic_reply_24dp")
    private val editIcon = icon("ic_edit_24dp")

    private var downX = 0f
    private var downY = 0f

    /** The message under the finger, while the gesture may still become a swipe. */
    private var message: Message? = null
    private var swiping = false
    private var editing = false

    /** Whether this swipe replies first and edits only when pulled further: your own message, without [instantEdit]. */
    private var twoStep = false
    private var editOnly = false
    private var shift = 0f
    private var armed = false
    private val rows = ArrayList<View>()

    fun attach() {
        list.addOnItemTouchListener(this)
        list.addItemDecoration(this)
    }

    fun detach() {
        list.removeOnItemTouchListener(this)
        list.removeItemDecoration(this)
        slideBack()
    }

    private fun icon(name: String): Drawable? {
        val id = Utils.getResId(name, "drawable")
        if (id == 0) return null
        val drawable = ContextCompat.getDrawable(context, id)?.mutate() ?: return null
        drawable.setTint(ThemeUi.color(context, "colorInteractiveNormal", 0xffb9bbbe.toInt()))
        return drawable
    }

    override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                reset()
                downX = e.x
                downY = e.y
                val under = messageAt(e.x, e.y)
                if (under != null && !chatSlidAside() && (!ownOnly() || QuickActions.isOwn(under)) &&
                    (QuickActions.canEdit(under) || QuickActions.canReply(under))
                ) {
                    message = under
                    list.parent?.requestDisallowInterceptTouchEvent(true)
                }
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                val target = message ?: return false
                if (swiping) return true
                val dx = e.x - downX
                val dy = e.y - downY
                if (-dx > slop && -dx > Math.abs(dy)) {
                    begin(target)
                    return true
                }
                // Scrolling, or a swipe to the right for the channels: theirs.
                if (dx > slop || (Math.abs(dy) > slop && Math.abs(dy) >= Math.abs(dx))) handBack()
                return false
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!swiping) handBack()
                return false
            }
        }
        return false
    }

    override fun onTouchEvent(rv: RecyclerView, e: MotionEvent) {
        if (!swiping) return
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                // A little resistance, and never further than [farthest].
                shift = Math.max(-farthest, Math.min(0f, (e.x - downX) * 0.7f))
                for (row in rows) row.translationX = shift
                val past = -shift >= trigger
                val edit = editOnly || (twoStep && -shift >= editTrigger)
                // A tick each time letting go would do something else: reply, then edit.
                if (past && (!armed || edit != editing)) list.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                armed = past
                editing = edit
                list.invalidate()
            }
            MotionEvent.ACTION_UP -> {
                val target = message
                val act = armed
                slideBack()
                if (act && target != null) {
                    if (editing) QuickActions.edit(target) else QuickActions.reply(target)
                }
                reset()
            }
            MotionEvent.ACTION_CANCEL -> {
                slideBack()
                reset()
            }
        }
    }

    override fun onRequestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
        // A view in the message (like a scrolling gallery) took the gesture.
        if (disallowIntercept && !swiping) reset()
    }

    override fun onDrawOver(c: Canvas, parent: RecyclerView, state: RecyclerView.State) {
        if (!swiping || rows.isEmpty() || shift == 0f) return
        val icon = (if (editing) editIcon else replyIcon) ?: return
        var top = Int.MAX_VALUE
        var bottom = Int.MIN_VALUE
        for (row in rows) {
            top = Math.min(top, row.top)
            bottom = Math.max(bottom, row.bottom)
        }
        val centerX = (parent.width + shift / 2).toInt()
        // In the middle of the message's part that's on screen, so a tall message still shows it.
        val centerY = (Math.max(top, 0) + Math.min(bottom, parent.height)) / 2
        icon.setBounds(centerX - iconSize / 2, centerY - iconSize / 2, centerX + iconSize / 2, centerY + iconSize / 2)
        icon.alpha = (255 * Math.min(1f, -shift / trigger)).toInt()
        icon.draw(c)
    }

    private fun begin(target: Message) {
        swiping = true
        val canEdit = QuickActions.canEdit(target)
        editOnly = canEdit && (!QuickActions.canReply(target) || instantEdit())
        twoStep = canEdit && !editOnly
        editing = editOnly
        farthest = if (twoStep) longFarthest else shortFarthest
        rows.clear()
        var i = 0
        while (i < list.childCount) {
            val child = list.getChildAt(i++)
            if (partOf(child, target.id)) rows.add(child)
        }
    }

    /**
     * Whether [child] is one of the rows of message [id]: those [messageOf] knows, the rows of invites, gifts and
     * the like, which only keep the message's id, and Aliucord's row under a forward that opens the original (its
     * key is its type and the message's id). They all slide together, or that row stayed behind.
     */
    private fun partOf(child: View, id: Long): Boolean = messageOf(child)?.id == id || otherRowOf(child) == id

    /** The message id of a row [messageOf] doesn't know, from [partOf]'s list, or null. */
    private fun otherRowOf(child: View): Long? {
        val position = list.getChildAdapterPosition(child)
        if (position == RecyclerView.NO_POSITION) return null
        val adapter = list.adapter as? WidgetChatListAdapter ?: return null
        val entry = try {
            adapter.getItem(position)
        } catch (_: Throwable) {
            null
        } ?: return null
        return when (entry) {
            is InviteEntry -> entry.messageId
            is GiftEntry -> entry.messageId
            is GuildTemplateEntry -> entry.messageId
            is GameInviteEntry -> entry.messageId
            is StageInviteEntry -> entry.messageId
            is SpotifyListenTogetherEntry -> entry.messageId
            else -> {
                if (entry.javaClass.name != FORWARD_SOURCE) return null
                entry.key.substringAfter('-').toLongOrNull()
            }
        }
    }

    /**
     * The message under the finger. A row that only keeps its message's id (a forward's footer, an invite) starts a
     * swipe too, for the message it belongs to, found among the rows on screen.
     */
    private fun messageAt(x: Float, y: Float): Message? {
        val child = list.findChildViewUnder(x, y) ?: return null
        messageOf(child)?.let { return it }
        val id = otherRowOf(child) ?: return null
        var i = 0
        while (i < list.childCount) {
            val message = messageOf(list.getChildAt(i++))
            if (message?.id == id) return message
        }
        return null
    }

    private fun messageOf(child: View): Message? {
        val position = list.getChildAdapterPosition(child)
        if (position == RecyclerView.NO_POSITION) return null
        val adapter = list.adapter as? WidgetChatListAdapter ?: return null
        return try {
            QuickActions.messageOf(adapter.getItem(position))
        } catch (_: Throwable) {
            null
        }
    }

    /** Whether a side panel is open: the chat (or a view holding it) has been moved sideways. */
    private fun chatSlidAside(): Boolean {
        var view: View? = list
        while (view != null) {
            if (Math.abs(view.translationX) > 1f) return true
            view = view.parent as? View
        }
        return false
    }

    private fun handBack() {
        if (message != null) list.parent?.requestDisallowInterceptTouchEvent(false)
        message = null
    }

    private fun slideBack() {
        // Moving a row only redraws the row, so the list is redrawn with it, for what the list draws beside the message
        // (a forward's bar). One row is enough to do it; the listener is taken off again at the end.
        var first = true
        for (row in rows) {
            val slide = row.animate().translationX(0f).setDuration(SLIDE_BACK_MS)
            if (first) {
                val owner = list
                slide.setUpdateListener { owner.invalidate() }
                slide.withEndAction {
                    row.animate().setUpdateListener(null)
                    owner.invalidate()
                }
                first = false
            } else {
                slide.setUpdateListener(null)
            }
            slide.start()
        }
        rows.clear()
        list.invalidate()
    }

    private fun reset() {
        message = null
        swiping = false
        editing = false
        twoStep = false
        editOnly = false
        armed = false
        shift = 0f
    }

    private companion object {
        const val SLIDE_BACK_MS = 150L

        /** Aliucord's row under a forward that says where it's from and opens the original. */
        const val FORWARD_SOURCE = "com.aliucord.coreplugins.forwardedmessages.ForwardSourceChatEntry"
    }
}
