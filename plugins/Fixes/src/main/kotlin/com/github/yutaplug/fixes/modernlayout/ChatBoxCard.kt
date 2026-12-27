package com.github.yutaplug.fixes.modernlayout

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RelativeLayout
import android.widget.TextView
import com.aliucord.Utils
import com.github.yutaplug.fixes.ChatBoxScroll
import com.github.yutaplug.fixes.ThemeUi

/**
 * One chat box as newer Discord's: the card is drawn by the row that holds its parts ([bar]), and the parts lose their
 * own backgrounds. They stay where Discord, Fixes and other plugins look for them, but for the gift button, which moves
 * next to the emoji button. Kept in a tag on [bar], so it goes with it.
 */
internal class ChatBoxCard private constructor(
    private val bar: RelativeLayout,
    private val left: LinearLayout,
    private val input: LinearLayout,
    private val send: View,
    private val text: TextView,
    private val gallery: View,
    private val gift: View,
    private val expand: View,
) {
    private val context = bar.context

    /** What a view looked like before. */
    private class Before(val view: View) {
        private val background: Drawable? = view.background
        private val tint: ColorStateList? = view.backgroundTintList
        private val params: ViewGroup.LayoutParams = view.layoutParams
        private val padding = intArrayOf(view.paddingLeft, view.paddingTop, view.paddingRight, view.paddingBottom)

        fun undo() {
            view.background = background
            view.backgroundTintList = tint
            view.layoutParams = params
            view.setPadding(padding[0], padding[1], padding[2], padding[3])
        }
    }

    private val befores = ArrayList<Before>()
    private val giftPlace = left.indexOfChild(gift)
    private val textSize = text.textSize
    private val clipped = bar.clipToOutline
    private val outline: ViewOutlineProvider? = bar.outlineProvider

    private fun dp(value: Int) = ThemeUi.dp(context, value)

    private fun dress() {
        change(bar)
        bar.background = GradientDrawable().apply {
            setColor(ModernColors.card(context))
            setStroke(Math.max(1, dp(1)), ModernColors.line(context))
            cornerRadius = dp(16).toFloat()
        }
        // Discord's "no permission" message covers the whole row, in a color of its own.
        bar.outlineProvider = ViewOutlineProvider.BACKGROUND
        bar.clipToOutline = true
        bar.layoutParams = LinearLayout.LayoutParams(bar.layoutParams as LinearLayout.LayoutParams).apply {
            setMargins(dp(16), dp(4), dp(16), dp(8))
        }

        change(input)
        input.background = null
        input.setPadding(dp(2), input.paddingTop, input.paddingRight, input.paddingBottom)
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)

        val sendParams = RelativeLayout.LayoutParams(send.layoutParams as RelativeLayout.LayoutParams)
        change(send)
        // A square like newer Discord's. Its color is a tint, which stays.
        send.background = GradientDrawable().apply {
            setColor(Color.BLACK)
            cornerRadius = dp(8).toFloat()
        }
        send.layoutParams = sendParams.apply {
            width = dp(36)
            height = dp(36)
            setMargins(dp(4), dp(10), dp(10), dp(10))
        }

        // The emoji button, and the dot on it, which keeps its place on the icon.
        input.findViewById<View>(Utils.getResId("expression_btn", "id"))?.let { button ->
            change(button)
            flat(button)
            narrow(button)
        }
        input.findViewById<View>(Utils.getResId("expression_btn_badge", "id"))?.let { dot ->
            val place = FrameLayout.LayoutParams(dot.layoutParams as FrameLayout.LayoutParams)
            change(dot)
            dot.layoutParams = place.apply { rightMargin -= dp(4) }
        }

        change(gift)
        flat(gift)
        narrow(gift)
        ChatBoxScroll.keepRight(input)
        left.removeView(gift)
        val emoji = input.findViewById<View>(Utils.getResId("expression_btn_container", "id"))
        input.addView(
            gift,
            if (emoji == null) input.childCount else input.indexOfChild(emoji),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER_VERTICAL
            },
        )
    }

    private var typingLineDone = false

    /**
     * The line over the chat box ("Slowmode is enabled", who's typing) is a band in the channel list's color. In newer
     * Discord it's on the chat's own, which messages fade out into. With a see-through theme it stays Discord's: that
     * color wouldn't hide the messages under the text.
     */
    private fun dressTypingLine() {
        typingLineDone = true
        val overlay = bar.rootView.findViewById<View>(Utils.getResId("widget_chat_overlay_actions", "id"))
        val line = overlay?.findViewById<View>(Utils.getResId("chat_overlay_typing", "id")) ?: return
        val chat = ThemeUi.color(context, "colorBackgroundPrimary", 0)
        if (chat ushr 24 != 0xFF) return
        change(line)
        // The colors are spread evenly: the first fifth fades, which ends where the text starts.
        line.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(chat and 0xFFFFFF, chat, chat, chat, chat, chat),
        )
    }

    /** After each of Discord's updates, so also as you type: only does something for what changed. */
    fun update() {
        // Its own fragment, so it's only found once the chat box is on the screen with it.
        if (!typingLineDone && bar.isAttachedToWindow) dressTypingLine()
        // Discord swaps its buttons on the left for an arrow once you type, and only brings them back when you tap it or
        // send, not when you clear the text. Without the arrow, the gift button hides just while there is text.
        if (expand.visibility == View.VISIBLE) {
            expand.visibility = View.GONE
            gallery.visibility = View.VISIBLE
            if (text.length() == 0) gift.visibility = View.VISIBLE
        }
        // The + and the buttons that fixes and plugins put next to it, which can come later.
        var i = 0
        while (i < left.childCount) {
            val button = left.getChildAt(i++)
            if (button === expand || isChanged(button)) continue
            val params = LinearLayout.LayoutParams(button.layoutParams as LinearLayout.LayoutParams)
            change(button)
            flat(button)
            button.layoutParams = params.apply { rightMargin = 0 }
        }
        // Those inside the text field, like silent typing.
        i = 0
        while (i < input.childCount) {
            val button = input.getChildAt(i++)
            if (button !is ImageView || isChanged(button)) continue
            change(button)
            flat(button)
            narrow(button)
        }
        // Theirs where Send goes, like the microphone.
        i = 0
        while (i < bar.childCount) {
            val button = bar.getChildAt(i++)
            if (button !is ImageView || isChanged(button)) continue
            val params = RelativeLayout.LayoutParams(button.layoutParams as RelativeLayout.LayoutParams)
            change(button)
            flat(button)
            narrow(button)
            button.layoutParams = params.apply {
                rightMargin = dp(12)
                // Right after the emoji button: over the gap Discord leaves after the text field (8dp) and its padding (4dp).
                leftMargin = -dp(12)
            }
        }
    }

    private fun isChanged(view: View): Boolean {
        var i = 0
        while (i < befores.size) if (befores[i++].view === view) return true
        return false
    }

    private fun change(view: View) {
        befores.add(Before(view))
    }

    /** No circle behind [button], only a rounded square while it's pressed or pointed at. */
    private fun flat(button: View) {
        button.backgroundTintList = null
        val square = CenteredSquare(dp(HIGHLIGHT), dp(8).toFloat())
        button.background = RippleDrawable(ColorStateList.valueOf(ModernColors.pressed(context)), null, square)
    }

    /** Makes [button], with its 24dp icon, as wide as its highlight, so those next to each other touch but don't overlap. */
    private fun narrow(button: View) {
        button.minimumWidth = 0
        button.setPadding(dp(4), dp(8), dp(4), dp(8))
    }

    fun undo() {
        bar.setTag(tagKey, null)
        input.removeView(gift)
        left.addView(gift, Math.min(giftPlace, left.childCount))
        for (before in befores) before.undo()
        befores.clear()
        bar.outlineProvider = outline
        bar.clipToOutline = clipped
        text.setTextSize(TypedValue.COMPLEX_UNIT_PX, textSize)
    }

    companion object {
        private const val HIGHLIGHT = 32

        /** Names a view of an unrelated screen: tags need a resource id. */
        private val tagKey by lazy { Utils.getResId("view_premium_marketing_marketing_title", "id") }

        /** The card [bar] (the parent of `main_input_container`) is drawn as, or null while it has Discord's look. */
        fun of(bar: View): ChatBoxCard? = if (tagKey == 0) null else bar.getTag(tagKey) as? ChatBoxCard

        /** Null when the chat box isn't laid out as expected. */
        fun make(bar: RelativeLayout): ChatBoxCard? {
            if (tagKey == 0 || bar.layoutParams !is LinearLayout.LayoutParams) return null
            fun <T : View> part(name: String): T? = bar.findViewById(Utils.getResId(name, "id"))
            val left = part<LinearLayout>("left_btns_container") ?: return null
            val gift = part<View>("gift_btn") ?: return null
            if (gift.parent !== left) return null
            val card = ChatBoxCard(
                bar,
                left,
                part("main_input_container") ?: return null,
                part("send_btn_container") ?: return null,
                part("text_input") ?: return null,
                part("gallery_btn") ?: return null,
                gift,
                part("expand_btn") ?: return null,
            )
            bar.setTag(tagKey, card)
            card.dress()
            return card
        }
    }
}
