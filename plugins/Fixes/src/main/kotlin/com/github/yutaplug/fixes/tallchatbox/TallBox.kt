package com.github.yutaplug.fixes.tallchatbox

import android.animation.LayoutTransition
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RelativeLayout
import androidx.constraintlayout.widget.ConstraintLayout
import com.discord.panels.OverlappingPanelsLayout
import com.discord.stores.StoreStream
import com.github.yutaplug.fixes.ThemeUi

/**
 * One chat box ([bar] is the row with the text field and its buttons) that can be made taller than Discord's five lines.
 *
 * Taller, the row has a set height and the messages end above it, as they do when the keyboard opens. In full screen,
 * everything from the row up to the chat's page fills what's there, so Android itself keeps it right when the keyboard
 * or the emoji panel opens. The messages keep their size meanwhile, unseen: a list without any height forgets its place.
 *
 * The buttons in the row are centered in it. They're only drawn lower, so that they stay where they were on the screen.
 */
internal class TallBox private constructor(
    private val bar: RelativeLayout,
    private val input: LinearLayout,
    private val text: EditText,
    private val left: ViewGroup,
    private val send: View,
    private val icons: Icons,
    /** The part of the room for the chat it takes, in percent. [FULL_SCREEN] for all of it. */
    private val percent: () -> Int,
    private val shownWhen: () -> Shown,
    private val opened: (TallBox) -> Unit,
) {
    class Icons(val expand: () -> Drawable?, val collapse: () -> Drawable?, val fill: () -> Drawable?, val unfill: () -> Drawable?)

    /** When there's a button to expand it, besides from five lines on. */
    enum class Shown { FIVE_LINES, EMPTY_TOO, ALWAYS }

    private enum class Size { NORMAL, TALL, FULL }

    /** A view's height before, which only this and nothing else of its layout is put back from. */
    private class Before(val view: View) {
        private val height = view.layoutParams.height
        private val weight = (view.layoutParams as? LinearLayout.LayoutParams)?.weight ?: 0f

        fun undo() = set(view, height, weight)
    }

    /** What's hidden in full screen, and the chat list's own place. */
    private class Held(val messages: View, val lines: List<View>) {
        private val params = messages.layoutParams as ConstraintLayout.LayoutParams
        private val height = params.height
        private val bias = params.verticalBias

        fun hold(away: Float) {
            if (messages.height > 0) params.height = messages.height
            params.verticalBias = 0f
            messages.layoutParams = params
            messages.visibility = View.INVISIBLE
            // Not by their visibility, which Discord sets itself all the time.
            for (line in lines) line.translationX = away
        }

        fun release() {
            params.height = height
            params.verticalBias = bias
            messages.layoutParams = params
            messages.visibility = View.VISIBLE
            for (line in lines) line.translationX = 0f
        }
    }

    private val context = bar.context
    private val toggle = BoxButton(context) { set(if (size == Size.NORMAL) wantedSize() else Size.NORMAL) }
    private val fill = BoxButton(context) { set(if (size == Size.FULL) smallerSize() else Size.FULL) }

    private var size = Size.NORMAL
    private val befores = ArrayList<Before>()
    private var held: Held? = null
    private var page: ConstraintLayout? = null
    private var gravityBefore = text.gravity

    /** The row's height when it was made taller. */
    private var normalHeight = 0
    private var shifted = false

    /** The channel it was made taller in. */
    var channel = 0L
        private set

    val isTall: Boolean get() = size != Size.NORMAL
    val textLength: Int get() = text.length()

    private val follow = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> place() }

    /** Discord slides what's in the row when you start or stop typing, without a layout for each step. */
    private val moved = object : LayoutTransition.TransitionListener {
        override fun startTransition(transition: LayoutTransition, container: ViewGroup, view: View, type: Int) {
            if (view !== left || watched != null) return
            watched = bar.viewTreeObserver.also { it.addOnPreDrawListener(slide) }
        }

        override fun endTransition(transition: LayoutTransition, container: ViewGroup, view: View, type: Int) {
            if (view === left) stopSliding()
            place()
        }
    }

    /** Only there while the buttons on the left are sliding. */
    private var watched: ViewTreeObserver? = null
    private val slide = ViewTreeObserver.OnPreDrawListener {
        place()
        true
    }

    private fun stopSliding() {
        val observer = watched ?: return
        watched = null
        // The one it was added to is dead once the chat box left the screen; its listeners moved to the current one.
        (if (observer.isAlive) observer else bar.viewTreeObserver).removeOnPreDrawListener(slide)
    }

    /** The keyboard, the emoji panel or a resized window leave more or less room, and the server can close the chat box. */
    private val followPage = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
        if (!isTall) return@OnLayoutChangeListener
        // Not in the middle of a layout.
        if (!isShownOnPage()) {
            bar.post { if (!isShownOnPage()) collapse() }
        } else if (size == Size.TALL && bar.layoutParams.height != tallHeight()) {
            bar.post { if (size == Size.TALL) set(bar, tallHeight(), 0f) }
        }
    }

    private fun dp(value: Int) = ThemeUi.dp(context, value)

    private fun start() {
        for (button in arrayOf(toggle, fill)) {
            // Centered, and moved from there: a row that's as tall as what's in it can't have anything at its bottom.
            val params = RelativeLayout.LayoutParams(dp(BUTTON_WIDTH), dp(BUTTON_HEIGHT))
            params.addRule(RelativeLayout.CENTER_VERTICAL)
            params.addRule(RelativeLayout.ALIGN_PARENT_LEFT)
            bar.addView(button, params)
        }
        bar.addOnLayoutChangeListener(follow)
        text.addOnLayoutChangeListener(follow)
        bar.layoutTransition?.addTransitionListener(moved)
        fitRoom()
        place()
    }

    /** After Discord's own update or a changed option. */
    fun update() {
        fitRoom()
        place()
    }

    fun undo() {
        collapse()
        bar.removeOnLayoutChangeListener(follow)
        text.removeOnLayoutChangeListener(follow)
        bar.layoutTransition?.removeTransitionListener(moved)
        stopSliding()
        setRoom(0)
        bar.removeView(toggle)
        bar.removeView(fill)
        bar.setTag(tagKey, null)
    }

    // region sizes

    private fun wantedSize() = if (percent() >= FULL_SCREEN) Size.FULL else smallerSize(Size.FULL)

    /** Tall, or [otherwise] when there's no room for it to make a difference, like in landscape. */
    private fun smallerSize(otherwise: Size = Size.NORMAL): Size {
        val page = findPage() ?: return Size.NORMAL
        if (percent() >= FULL_SCREEN) return otherwise
        val normal = if (isTall) normalHeight else bar.height
        return if (room(page) - dp(LEAST_CHAT) < normal + 2 * text.lineHeight) otherwise else Size.TALL
    }

    private fun findPage(): ConstraintLayout? {
        var view: View = bar
        while (view.parent !is ConstraintLayout) view = view.parent as? View ?: return null
        return (view.parent as ConstraintLayout).takeIf { messagesOn(it)?.parent === it }
    }

    // Not Utils.getResId: these are names of layouts too.
    private fun messagesOn(page: View): View? = page.findViewById(ThemeUi.resourceId("widget_chat_list", "id"))

    /** What the page has the chat box in. */
    private fun outer(page: ConstraintLayout): View {
        var view: View = bar
        while (view.parent !== page) view = view.parent as View
        return view
    }

    /** From the title bar to the keyboard, the emoji panel or the end of the page. */
    private fun room(page: ConstraintLayout): Int {
        val column = bar.parent as ViewGroup
        var below = 0
        var i = column.indexOfChild(bar) + 1
        while (i < column.childCount) {
            val part = column.getChildAt(i++)
            if (part.visibility != View.GONE) below += part.height
        }
        return outer(page).bottom - (messagesOn(page)?.top ?: 0) - below
    }

    private fun tallHeight(): Int {
        val page = page ?: return normalHeight
        // The modern emoji panel is being dragged over the text field.
        if (isPanelOverText()) return bar.layoutParams.height
        val room = room(page)
        val wanted = Math.max(normalHeight + 2 * text.lineHeight, room * percent() / 100)
        return Math.max(normalHeight, Math.min(wanted, room - dp(LEAST_CHAT)))
    }

    private fun panel(): View? = (bar.parent as? View)?.findViewById(ThemeUi.resourceId("expression_tray_container", "id"))

    private fun isPanelOverText(): Boolean {
        val panel = panel() ?: return false
        return panel.visibility == View.VISIBLE && ((panel.layoutParams as? ViewGroup.MarginLayoutParams)?.topMargin ?: 0) < 0
    }

    /** Not when the server's rules or a timeout took its place. */
    private fun isShownOnPage(): Boolean {
        var view: View = bar
        while (view !== page) {
            if (view.visibility != View.VISIBLE) return false
            view = view.parent as? View ?: return false
        }
        return true
    }

    fun collapse() = set(Size.NORMAL)

    private fun set(wanted: Size) {
        if (wanted == size) return
        val chat = page ?: findPage() ?: return
        if (size == Size.NORMAL) {
            page = chat
            normalHeight = bar.height
            gravityBefore = text.gravity
            text.gravity = Gravity.TOP or Gravity.START
            channel = StoreStream.getChannelsSelected().id
            chat.addOnLayoutChangeListener(followPage)
            opened(this)
        }
        for (before in befores) before.undo()
        befores.clear()
        held?.release()
        held = null
        size = wanted
        when (wanted) {
            Size.NORMAL -> {
                chat.removeOnLayoutChangeListener(followPage)
                page = null
                text.gravity = gravityBefore
            }
            Size.TALL -> {
                fillRow()
                stretch(bar, tallHeight(), 0f)
            }
            Size.FULL -> {
                fillRow()
                fillPage(chat)
            }
        }
        update()
        text.post {
            val cursor = text.selectionEnd
            if (cursor >= 0) text.bringPointIntoView(cursor)
        }
    }

    private fun stretch(view: View, height: Int, weight: Float) {
        befores.add(Before(view))
        set(view, height, weight)
    }

    private fun fillRow() {
        stretch(input, ViewGroup.LayoutParams.MATCH_PARENT, 0f)
        stretch(text, ViewGroup.LayoutParams.MATCH_PARENT, (text.layoutParams as LinearLayout.LayoutParams).weight)
    }

    private fun fillPage(chat: ConstraintLayout) {
        var view: View = bar
        while (view !== chat) {
            val around = view.parent as View
            when {
                // Between the title bar and what's below it.
                around === chat -> stretch(view, 0, 0f)
                around is LinearLayout -> stretch(view, 0, 1f)
                else -> stretch(view, ViewGroup.LayoutParams.MATCH_PARENT, 0f)
            }
            view = around
        }
        val lines = LINES.mapNotNull { name -> chat.findViewById<View>(ThemeUi.resourceId(name, "id")) }
        held = Held(messagesOn(chat) ?: return, lines).also { it.hold(2f * chat.width) }
    }

    /** Whether Back made it small again. Anything open over it, like the emoji panel or the channel list, goes first. */
    fun handleBack(window: View?): Boolean {
        if (!isTall || window == null || bar.rootView !== window || !bar.isShown) return false
        if (panel()?.visibility == View.VISIBLE) return false
        var view: View? = bar
        while (view != null) {
            if (view is OverlappingPanelsLayout && view.selectedPanel != OverlappingPanelsLayout.Panel.CENTER) return false
            view = view.parent as? View
        }
        collapse()
        return true
    }

    // endregion

    // region buttons

    private val cannotSend: View? = bar.findViewById(ThemeUi.resourceId("cannot_send_text", "id"))

    private fun canSend() = cannotSend?.visibility != View.VISIBLE

    /**
     * Whether the button has a place of its own after the + instead of one under it, which takes about five lines. When
     * it's always shown, that's the same however many lines there are: with more width for the text, five lines could
     * become four, and back.
     */
    private fun isBeside(): Boolean {
        val shown = shownWhen()
        return when {
            shown == Shown.ALWAYS -> true
            isTall -> normalHeight < dp(LEAST_FOR_UNDER)
            else -> shown == Shown.EMPTY_TOO && text.length() == 0
        }
    }

    /** Makes room for the button between the + and the text field. Discord only ever changes that field's right margin. */
    private fun setRoom(room: Int) {
        val params = input.layoutParams as RelativeLayout.LayoutParams
        if (params.leftMargin == room) return
        params.leftMargin = room
        input.layoutParams = params
    }

    private fun fitRoom() = setRoom(if (canSend() && isBeside()) dp(ROOM) else 0)

    /** After each layout of the row, so also as you type. */
    private fun place() {
        val beside = isBeside()
        // Not by the field's own limit, which Discord sets to one line while it's empty.
        val shows = canSend() && (beside || isTall || text.lineCount >= DISCORDS_LINES)
        if (!shows && !toggle.shown && !fill.shown && !shifted) return

        val height = bar.height
        val normal = if (isTall) normalHeight else height
        shift(if (isTall) Math.max(0, height - normal) / 2f else 0f)

        toggle.shown = shows
        fill.shown = shows && isTall && percent() < FULL_SCREEN
        if (!shows) return
        val opacity = (left.findViewById<View>(ThemeUi.resourceId("gallery_btn", "id")) as? ImageView)?.imageAlpha ?: 0xFF
        toggle.show(if (isTall) icons.collapse else icons.expand, isTall, opacity, if (isTall) "Collapse chat box" else "Expand chat box")
        if (beside) {
            toggle.translationX = left.right + dp(FROM_LEFT) - dp(BUTTON_WIDTH) / 2f
            // In line with the +.
            toggle.translationY = if (isTall) Math.max(0, height - normal) / 2f else 0f
        } else {
            // In the middle of what's under the button on the left, which is 40dp.
            val fromEnd = Math.max(dp(BUTTON_HEIGHT) / 2, (normal / 2 - dp(20)) / 2)
            toggle.translationX = (middleOfLeft() ?: middleOfRight()) - dp(BUTTON_WIDTH) / 2
            toggle.translationY = height / 2f - fromEnd
        }
        if (!fill.shown) return
        val full = size == Size.FULL
        fill.show(if (full) icons.unfill else icons.fill, full, opacity, if (full) "Exit full screen" else "Full screen")
        fill.translationX = middleOfRight() - dp(BUTTON_WIDTH) / 2
        fill.translationY = dp(FILL_FROM_TOP) - height / 2f
    }

    /** The + or, once you type, Discord's arrow. Null when both are hidden. */
    private fun middleOfLeft(): Float? {
        var i = 0
        while (i < left.childCount) {
            val button = left.getChildAt(i++)
            if (button.visibility == View.VISIBLE && button.width > 0) return left.left + button.left + button.width / 2f
        }
        return null
    }

    /** Send, or the last button in the text field while there's nothing to send. */
    private fun middleOfRight(): Float {
        if (send.visibility == View.VISIBLE && send.width > 0) return send.left + send.width / 2f
        val last = input.getChildAt(input.childCount - 1)
        if (last !== text && last.visibility == View.VISIBLE && last.width > 0) return input.left + last.left + last.width / 2f
        return bar.width - dp(28).toFloat()
    }

    private fun shift(by: Float) {
        shifted = by != 0f
        for (row in arrayOf<ViewGroup>(bar, input)) {
            var i = 0
            while (i < row.childCount) {
                val part = row.getChildAt(i++)
                if (part === input || part === text || part === toggle || part === fill) continue
                // Something laid over the whole row stays there, like the bar while recording a voice message.
                val wanted = if (part.height > normalHeight) 0f else by
                if (part.translationY != wanted) part.translationY = wanted
            }
        }
    }

    // endregion

    companion object {
        const val FULL_SCREEN = 100

        private const val DISCORDS_LINES = 5
        private const val BUTTON_WIDTH = 40
        private const val BUTTON_HEIGHT = 32

        /** The room it gets next to the +, and its middle from the left of that, in dp. */
        private const val ROOM = 32
        private const val FROM_LEFT = 12

        /** The least height of the row, in dp, for the button to fit under the +. */
        private const val LEAST_FOR_UNDER = 96

        /** The middle of the full screen button, in dp. */
        private const val FILL_FROM_TOP = 26

        /** What's always left of the messages, in dp, but in full screen. */
        private const val LEAST_CHAT = 48

        /** What lies over the messages: who's typing, the jump button, and the bars at the top. */
        private val LINES =
            arrayOf("widget_chat_overlay_actions", "widget_status", "widget_thread_status", "widget_forum_post_status", "unread")

        /** Names a view of an unrelated screen: tags need a resource id. */
        private val tagKey by lazy { ThemeUi.resourceId("view_premium_marketing_marketing_subtitle", "id") }

        private fun set(view: View, height: Int, weight: Float) {
            val params = view.layoutParams
            params.height = height
            (params as? LinearLayout.LayoutParams)?.weight = weight
            view.layoutParams = params
        }

        /** Null when [root] has no chat box, it isn't laid out as expected, or it was done already. */
        fun make(
            root: View,
            icons: Icons,
            percent: () -> Int,
            shownWhen: () -> Shown,
            opened: (TallBox) -> Unit,
        ): TallBox? {
            fun <T : View> part(name: String): T? = root.findViewById(ThemeUi.resourceId(name, "id"))
            val input = part<View>("main_input_container") as? LinearLayout ?: return null
            val bar = input.parent as? RelativeLayout ?: return null
            if (tagKey == 0 || bar.getTag(tagKey) != null || bar.parent !is LinearLayout) return null
            val text = part<View>("text_input") as? EditText ?: return null
            if (text.parent !== input) return null
            val left = part<View>("left_btns_container") as? ViewGroup ?: return null
            val send = part<View>("send_btn_container") ?: return null
            return TallBox(bar, input, text, left, send, icons, percent, shownWhen, opened).also {
                bar.setTag(tagKey, it)
                it.start()
            }
        }
    }
}
