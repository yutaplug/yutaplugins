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
import androidx.core.graphics.ColorUtils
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
    /** Whether the icons keep Discord's 24dp, closer together, instead of newer Discord's size. */
    private val bigIcons: Boolean,
) {
    private val context = bar.context

    /** What a view looked like before. */
    private class Before(val view: View) {
        private val background: Drawable? = view.background
        private val tint: ColorStateList? = view.backgroundTintList
        private val params: ViewGroup.LayoutParams = view.layoutParams
        private val padding = intArrayOf(view.paddingLeft, view.paddingTop, view.paddingRight, view.paddingBottom)
        private val scale = (view as? ImageView)?.scaleType

        fun undo() {
            if (view is ImageView) {
                view.scaleType = scale
                // Silent typing sets its button's own opacity.
                if (view.imageAlpha == DIM) view.imageAlpha = 0xFF
            }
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
    private val hint: ColorStateList? = text.hintTextColors

    /** Newer Discord's icons and hint are a bit darker than this version's in dark themes. */
    private val dims = ModernColors.strong(context).let { Color.red(it) + Color.green(it) + Color.blue(it) > 3 * 127 }

    private fun dp(value: Int) = ThemeUi.dp(context, value)

    private fun dress() {
        // Solid where it can be: messages go on behind it.
        val shade = ModernColors.chatBox(context)
        val chat = MessagesBehind.colorBehind(bar)
        change(bar)
        bar.background = GradientDrawable().apply {
            setColor(if (chat == null) shade else ColorUtils.compositeColors(shade, chat))
            cornerRadius = dp(18).toFloat()
        }
        // Discord's "no permission" message covers the whole row, in a color of its own.
        bar.outlineProvider = ViewOutlineProvider.BACKGROUND
        bar.clipToOutline = true
        bar.layoutParams = LinearLayout.LayoutParams(bar.layoutParams as LinearLayout.LayoutParams).apply {
            setMargins(dp(SIDE), dp(MessagesBehind.GAP), dp(SIDE), dp(8))
        }

        change(input)
        input.background = null
        val inputEnd = input.paddingRight
        input.setPadding(dp(if (bigIcons) 2 else 3), input.paddingTop, if (bigIcons) inputEnd else 0, input.paddingBottom)
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        if (dims) hint?.let { text.setHintTextColor(it.withAlpha(Color.alpha(it.defaultColor) * DIM / 0xFF)) }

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
            val place = FrameLayout.LayoutParams(button.layoutParams as FrameLayout.LayoutParams)
            change(button)
            flat(button)
            button.layoutParams = small(button, place)
        }
        input.findViewById<View>(Utils.getResId("expression_btn_badge", "id"))?.let { dot ->
            val place = FrameLayout.LayoutParams(dot.layoutParams as FrameLayout.LayoutParams)
            change(dot)
            dot.layoutParams = place.apply {
                if (bigIcons) {
                    rightMargin -= dp(4)
                } else {
                    rightMargin = dp(13)
                    bottomMargin = dp(12)
                }
            }
        }

        change(gift)
        flat(gift)
        ChatBoxScroll.keepRight(input)
        left.removeView(gift)
        val emoji = input.findViewById<View>(Utils.getResId("expression_btn_container", "id"))
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        input.addView(
            gift,
            if (emoji == null) input.childCount else input.indexOfChild(emoji),
            small(gift, LinearLayout.LayoutParams(wrap, wrap).apply { gravity = Gravity.CENTER_VERTICAL }),
        )
    }

    private var typingLineDone = false
    private var behind: MessagesBehind? = null

    /** The line over the chat box ("Slowmode is enabled", who's typing), and its padding on the left and right before. */
    private var typingLine: View? = null
    private var typingLeft = 0
    private var typingRight = 0

    /** Its text goes from one edge of the card to the other. Its background is [TypingLineFix]'s, so not kept here. */
    private fun fitTypingLine() {
        typingLineDone = true
        val overlay = bar.rootView.findViewById<View>(Utils.getResId("widget_chat_overlay_actions", "id"))
        val line = overlay?.findViewById<View>(Utils.getResId("chat_overlay_typing", "id")) ?: return
        typingLine = line
        typingLeft = line.paddingLeft
        typingRight = line.paddingRight
        line.setPadding(dp(SIDE), line.paddingTop, dp(SIDE), line.paddingBottom)
    }

    /** After each of Discord's updates, so also as you type: only does something for what changed. */
    fun update() {
        // Its own fragment, so it's only found once the chat box is on the screen with it.
        if (!typingLineDone && bar.isAttachedToWindow) {
            fitTypingLine()
            behind = MessagesBehind.make(bar)
        }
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
            if (button === expand) continue
            if (isChanged(button)) {
                fitIcon(button)
                continue
            }
            val params = LinearLayout.LayoutParams(button.layoutParams as LinearLayout.LayoutParams)
            change(button)
            flat(button)
            dim(button)
            button.layoutParams = params.apply {
                rightMargin = 0
                if (button === gallery && !bigIcons) leftMargin -= dp(2)
            }
            fitIcon(button)
        }
        // Those inside the text field, like silent typing.
        i = 0
        while (i < input.childCount) {
            val button = input.getChildAt(i++)
            if (button !is ImageView || isChanged(button)) continue
            val params = LinearLayout.LayoutParams(button.layoutParams as LinearLayout.LayoutParams)
            change(button)
            flat(button)
            button.layoutParams = small(button, params)
        }
        // Theirs where Send goes, like the microphone.
        i = 0
        while (i < bar.childCount) {
            val button = bar.getChildAt(i++)
            if (button !is ImageView || isChanged(button)) continue
            val params = RelativeLayout.LayoutParams(button.layoutParams as RelativeLayout.LayoutParams)
            change(button)
            flat(button)
            button.layoutParams = small(button, params).apply {
                // Right after the emoji button: over the gap Discord leaves after the text field (8dp), and with big icons
                // over the field's own padding too (4dp).
                val room = dp(if (bigIcons) 12 else 8)
                rightMargin = room
                leftMargin = -room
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

    /**
     * The icon and room newer Discord gives the buttons on the right: [button]'s, and in its [params], which it returns.
     * With [bigIcons], the button is only made as wide as its highlight, so those next to each other just touch.
     */
    private fun <T : ViewGroup.LayoutParams> small(button: View, params: T): T {
        if (bigIcons) {
            button.minimumWidth = 0
            button.setPadding(dp(4), dp(8), dp(4), dp(8))
            dim(button)
            return params
        }
        params.width = dp(WIDTH)
        params.height = dp(HEIGHT)
        val sides = (params.width - dp(ICON)) / 2
        val ends = (params.height - dp(ICON)) / 2
        button.minimumWidth = 0
        button.minimumHeight = 0
        button.setPadding(sides, ends, sides, ends)
        (button as? ImageView)?.scaleType = ImageView.ScaleType.FIT_CENTER
        dim(button)
        return params
    }

    /**
     * Makes the icon of the Activities button as big as those on the right. Discord's 20dp icons, like the compass, are
     * drawn without the margin its 24dp ones have, so they get smaller by as much. Its icon can be changed at any time.
     */
    private fun fitIcon(button: View) {
        if (bigIcons) return
        val params = button.layoutParams
        // The + keeps its size, and so does a button that's sized by its icon.
        if (button === gallery || button !is ImageView || params.width <= 0 || params.height <= 0) return
        val icon = Math.min(button.drawable?.intrinsicWidth ?: return, dp(24)) * ICON / 24
        val sides = (params.width - icon) / 2
        val ends = (params.height - icon) / 2
        if (button.paddingLeft != sides || button.paddingTop != ends) button.setPadding(sides, ends, sides, ends)
    }

    private fun dim(button: View) {
        if (dims && button is ImageView && button.imageAlpha == 0xFF) button.imageAlpha = DIM
    }

    fun undo() {
        bar.setTag(tagKey, null)
        behind?.undo()
        typingLine?.let { it.setPadding(typingLeft, it.paddingTop, typingRight, it.paddingBottom) }
        input.removeView(gift)
        left.addView(gift, Math.min(giftPlace, left.childCount))
        for (before in befores) before.undo()
        befores.clear()
        bar.outlineProvider = outline
        bar.clipToOutline = clipped
        text.setTextSize(TypedValue.COMPLEX_UNIT_PX, textSize)
        if (dims && hint != null) text.setHintTextColor(hint)
    }

    companion object {
        private const val HIGHLIGHT = 32

        /** Between the card and the screen's edges, in dp. */
        private const val SIDE = 16

        /** A button on the right and its icon, in dp. */
        private const val WIDTH = 41
        private const val HEIGHT = 40
        private const val ICON = 21

        /** The opacity that gives newer Discord's icon and hint colors on its dark card. */
        private const val DIM = 0xEB

        /** Names a view of an unrelated screen: tags need a resource id. */
        private val tagKey by lazy { Utils.getResId("view_premium_marketing_marketing_title", "id") }

        /** The card [bar] (the parent of `main_input_container`) is drawn as, or null while it has Discord's look. */
        fun of(bar: View): ChatBoxCard? = if (tagKey == 0) null else bar.getTag(tagKey) as? ChatBoxCard

        /** Null when the chat box isn't laid out as expected. */
        fun make(bar: RelativeLayout, bigIcons: Boolean): ChatBoxCard? {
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
                bigIcons,
            )
            bar.setTag(tagKey, card)
            card.dress()
            return card
        }
    }
}
