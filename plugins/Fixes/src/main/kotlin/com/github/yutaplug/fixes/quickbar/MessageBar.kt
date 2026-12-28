package com.github.yutaplug.fixes.quickbar

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.SystemClock
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import androidx.cardview.widget.CardView
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.discord.models.message.Message
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapter
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.messagegestures.QuickActions
import com.github.yutaplug.fixes.messagegestures.QuickReactions
import com.github.yutaplug.fixes.messagemenu.MessageRows

/**
 * The bar of actions under one message of the chat's [list]. It takes no focus, so the keyboard stays as it is, and a
 * touch anywhere else closes it and still does what it does there. It follows its message when new ones move it.
 */
internal class MessageBar(
    private val list: RecyclerView,
    val message: Message,
    private val actions: BarActions,
    private val above: Boolean,
    /** Runs a tapped action, with the message's text as it's shown. */
    private val onAction: (key: String, text: CharSequence) -> Unit,
    private val onClosed: (MessageBar) -> Unit,
) : ViewTreeObserver.OnPreDrawListener,
    View.OnAttachStateChangeListener {
    private var popup: PopupWindow? = null

    /** The one it was added to: a list that's gone from the screen has another. */
    private var drawing: ViewTreeObserver? = null
    private var width = 0
    private var height = 0

    /** Where the list and the bar were last. */
    private var listLeft = 0
    private var shownX = 0
    private var shownY = 0

    /** When it closed, on [SystemClock.uptimeMillis]. */
    var closedAt = 0L
        private set

    /** False when there's nothing to show, or the message isn't on screen anymore. */
    fun show(): Boolean {
        val keys = actions.fitting(message)
        if (keys.isEmpty() || !list.isAttachedToWindow || !list.isShown) return false
        val card = makeCard(keys) ?: return false
        val context = list.context
        val free = View.MeasureSpec.makeMeasureSpec(list.width - 2 * ThemeUi.dp(context, SIDE), View.MeasureSpec.AT_MOST)
        card.measure(free, View.MeasureSpec.UNSPECIFIED)
        width = card.measuredWidth
        height = card.measuredHeight
        val place = findPlace() ?: return false
        listLeft = leftOfList()
        shownX = place[0]
        shownY = place[1]
        val window = PopupWindow(card, width, height, false)
        window.isOutsideTouchable = true
        // Before Android 6 it only notices touches outside with a background.
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window.setOnDismissListener { closed() }
        window.showAtLocation(list, Gravity.NO_GRAVITY, shownX, shownY)
        popup = window
        drawing = list.viewTreeObserver.also { it.addOnPreDrawListener(this) }
        list.addOnAttachStateChangeListener(this)
        return true
    }

    fun close() {
        popup?.dismiss()
    }

    private fun closed() {
        popup = null
        closedAt = SystemClock.uptimeMillis()
        drawing?.let { if (it.isAlive) it.removeOnPreDrawListener(this) }
        drawing = null
        list.removeOnAttachStateChangeListener(this)
        onClosed(this)
    }

    /** Only while the bar is open. */
    override fun onPreDraw(): Boolean {
        val window = popup ?: return true
        val place = if (list.isShown && leftOfList() == listLeft) findPlace() else null
        if (place == null) {
            // Another channel, a side panel, or the message was deleted.
            window.dismiss()
        } else if (place[0] != shownX || place[1] != shownY) {
            shownX = place[0]
            shownY = place[1]
            window.update(shownX, shownY, -1, -1)
        }
        return true
    }

    override fun onViewAttachedToWindow(view: View) {}

    override fun onViewDetachedFromWindow(view: View) = close()

    private fun leftOfList(): Int = IntArray(2).also { list.getLocationInWindow(it) }[0]

    /** Whether [child] is one of the message's rows (its text, files, embeds, reactions). */
    private fun isPart(child: View): Boolean {
        val position = list.getChildAdapterPosition(child)
        if (position == RecyclerView.NO_POSITION) return false
        val adapter = list.adapter as? WidgetChatListAdapter ?: return false
        return try {
            QuickActions.messageOf(adapter.getItem(position))?.id == message.id
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Under the message, or over it with [above]. On the other side when there's no room, and at that edge of the chat
     * when the message fills the screen.
     */
    private fun findPlace(): IntArray? {
        var top = Int.MAX_VALUE
        var bottom = Int.MIN_VALUE
        var i = 0
        while (i < list.childCount) {
            val child = list.getChildAt(i++)
            if (!isPart(child)) continue
            top = Math.min(top, child.top)
            bottom = Math.max(bottom, child.bottom)
        }
        if (bottom == Int.MIN_VALUE) return null
        val end = list.height - list.paddingBottom
        val fitsUnder = bottom + height <= end
        val fitsOver = top - height >= 0
        val y = when {
            fitsOver && (above || !fitsUnder) -> Math.min(top, end) - height
            fitsUnder -> Math.max(bottom, 0)
            else -> if (above) 0 else end - height
        }
        val at = IntArray(2)
        list.getLocationInWindow(at)
        val side = ThemeUi.dp(list.context, SIDE)
        // In line with the messages' text, when it fits there.
        val x = Math.max(side, Math.min(ThemeUi.dp(list.context, TEXT_START), list.width - width - side))
        return intArrayOf(at[0] + x, at[1] + y)
    }

    /** The message's text as Discord's own menu gets it: without the last character, which is only there for its layout. */
    private fun shownText(): CharSequence {
        val id = Utils.getResId("chat_list_adapter_item_text", "id")
        var i = 0
        while (i < list.childCount) {
            val child = list.getChildAt(i++)
            if (!isPart(child)) continue
            val text = child.findViewById<TextView>(id)?.text ?: continue
            if (text.isNotEmpty()) return text.subSequence(0, text.length - 1)
        }
        return message.content ?: ""
    }

    /** Discord's floating menu card (the server long-press menu's), with the actions next to each other. */
    private fun makeCard(keys: List<String>): View? {
        val context = list.context
        val card = LayoutInflater.from(context).inflate(Utils.getResId("widget_guild_context_menu", "layout"), null) as? CardView
            ?: return null
        card.visibility = View.VISIBLE
        card.removeAllViews()
        card.radius = ThemeUi.dp(context, 8).toFloat()
        val row = LinearLayout(context)
        val edge = ThemeUi.dp(context, 4)
        row.setPadding(edge, 0, edge, 0)
        val size = ThemeUi.dp(context, 44)
        for (key in keys) row.addView(makeButton(key), LinearLayout.LayoutParams(size, size))
        val scroller = HorizontalScrollView(context)
        scroller.isHorizontalScrollBarEnabled = false
        scroller.addView(row)
        card.addView(scroller, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return card
    }

    private fun makeButton(key: String): View {
        val context = list.context
        val emoji = BarActions.emojiOf(key)
        val button: ImageView
        if (emoji != null) {
            button = SimpleDraweeView(context)
            QuickReactions.show(button, emoji)
        } else {
            button = ImageView(context)
            button.scaleType = ImageView.ScaleType.FIT_CENTER
            val icon = actions.iconOf(key, context)
            val color = if (MessageRows.isDanger(key)) RED else ThemeUi.color(context, "colorInteractiveNormal", 0xffb9bbbe.toInt())
            icon?.setTint(color)
            button.setImageDrawable(icon)
        }
        val inside = ThemeUi.dp(context, 10)
        button.setPadding(inside, inside, inside, inside)
        val ripple = android.util.TypedValue()
        if (context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, ripple, true)) {
            button.setBackgroundResource(ripple.resourceId)
        }
        val label = actions.labelOf(key, context)
        button.contentDescription = label
        button.setOnClickListener {
            val text = shownText()
            close()
            onAction(key, text)
        }
        button.setOnLongClickListener {
            Utils.showToast(label)
            true
        }
        return button
    }

    private companion object {
        /** Kept free on both sides, in dp. */
        const val SIDE = 8

        /** Where the text of messages starts, in dp. */
        const val TEXT_START = 64

        /** Discord's `status_red`. */
        const val RED = 0xffed4245.toInt()
    }
}
