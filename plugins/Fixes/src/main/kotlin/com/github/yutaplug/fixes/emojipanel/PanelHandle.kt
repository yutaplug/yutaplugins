package com.github.yutaplug.fixes.emojipanel

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Rect
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import androidx.constraintlayout.widget.ConstraintLayout
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.modernlayout.SheetHandle

/**
 * The bar at the top of the emoji panel, which drags it: up over the chat to its title bar, back down, and away. A tap
 * switches between the two heights.
 *
 * [tray] is the last part of the chat box's column, so as it grows it's pulled up over the row with the text box. The
 * messages keep their size and place meanwhile and only get covered: laying them out for each step would be slow, and
 * a list without any height forgets where it was.
 */
@SuppressLint("ViewConstructor")
internal class PanelHandle(
    private val tray: ViewGroup,
    /** The panel's height when it isn't expanded. */
    private val normalHeight: () -> Int,
    /** Called with how much taller than it's laid out now the panel is about to be. */
    private val resized: (Int) -> Unit,
    private val hide: () -> Unit,
) : View(tray.context) {
    private val bar = SheetHandle(context)
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val fling = ThemeUi.dp(context, 500).toFloat()

    private val visible = Rect()

    private var chat: Chat? = null
    private var animation: ValueAnimator? = null
    private var expanded = false

    private var speed: VelocityTracker? = null
    private var touchedAt = 0f
    private var startHeight = 0
    private var dragging = false

    init {
        contentDescription = "Resize panel"
        isClickable = true
    }

    /** The chat's page while the panel is over it. */
    private class Chat(val page: ConstraintLayout, val box: View, val messages: View, val overlay: View?) {
        private val params = messages.layoutParams as ConstraintLayout.LayoutParams
        private val heightBefore = params.height
        private val biasBefore = params.verticalBias
        private val overlayBefore = overlay?.visibility

        /** Holds the messages where they are, also when what they end at moves up. */
        fun hold() {
            params.height = messages.height
            params.verticalBias = 0f
            messages.layoutParams = params
            // The typing line and the jump button sit on the chat box, so they'd be pushed over the title bar.
            overlay?.visibility = INVISIBLE
        }

        fun release() {
            params.height = heightBefore
            params.verticalBias = biasBefore
            messages.layoutParams = params
            messages.clipBounds = null
            if (overlayBefore != null) overlay?.visibility = overlayBefore
        }
    }

    /** An attachment added above the text box, or a resized window, leaves the expanded panel less or more room. */
    private val follow = OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
        if (!expanded || dragging || animation != null) return@OnLayoutChangeListener
        val wanted = fullHeight(chat ?: return@OnLayoutChangeListener)
        // Not in the middle of a layout.
        if (wanted != tray.layoutParams.height && wanted > normalHeight()) {
            post { if (expanded && !dragging && animation == null) setHeight(wanted, wanted) }
        }
    }

    // region heights

    private fun findChat(): Chat? {
        var box: View = tray
        while (box.parent !is ConstraintLayout) box = box.parent as? View ?: return null
        val page = box.parent as ConstraintLayout
        // Not Utils.getResId: these are names of layouts too.
        val messages = page.findViewById<View>(ThemeUi.resourceId("widget_chat_list", "id")) ?: return null
        if (messages.parent !== page || messages.height == 0) return null
        return Chat(page, box, messages, page.findViewById(ThemeUi.resourceId("widget_chat_overlay_actions", "id")))
    }

    /** The row with the text box, right above the panel. */
    private fun row(): View? = (tray.parent as? ViewGroup)?.let { it.getChildAt(it.indexOfChild(tray) - 1) }

    private fun rowSpace(): Int {
        val row = row() ?: return 0
        if (row.visibility == GONE) return 0
        val margins = row.layoutParams as? ViewGroup.MarginLayoutParams
        return row.height + (margins?.topMargin ?: 0) + (margins?.bottomMargin ?: 0)
    }

    /**
     * Up to the title bar, leaving room for what's above the text box (attachments, who you're replying to). Only from
     * where things are on the screen: several steps of a drag can come before the next layout.
     */
    private fun fullHeight(chat: Chat): Int {
        val row = row()
        var above = row?.let { it.top - ((it.layoutParams as? ViewGroup.MarginLayoutParams)?.topMargin ?: 0) } ?: 0
        var around = tray.parent as View
        while (around !== chat.box) {
            above += around.top
            around = around.parent as? View ?: break
        }
        return bottomOf(chat) - chat.messages.top - Math.max(0, above)
    }

    /** Where the panel ends on the chat's page, which stays the same at any height. */
    private fun bottomOf(chat: Chat): Int {
        var around = tray.parent as View
        var below = around.height - tray.bottom
        while (around !== chat.box) {
            val outer = around.parent as? View ?: break
            below += outer.height - around.bottom
            around = outer
        }
        return chat.box.bottom - Math.max(0, below)
    }

    /**
     * With a see-through theme, what the panel is over would show through it: only what's above the panel is drawn, so
     * it has the theme's own background behind it, like at its normal height.
     */
    private fun cutOff(chat: Chat, height: Int, coveredRow: Int) {
        val messages = chat.messages
        visible.set(0, 0, messages.width, Math.max(0, bottomOf(chat) - height - messages.top))
        messages.clipBounds = visible
        val row = row() ?: return
        val margin = (row.layoutParams as? ViewGroup.MarginLayoutParams)?.bottomMargin ?: 0
        visible.set(0, 0, row.width, Math.max(0, Math.min(row.height, row.height + margin - coveredRow)))
        row.clipBounds = if (coveredRow > 0) visible else null
    }

    /** [height] of [full], with the text box covered by as much as the panel is on its way there. */
    private fun setHeight(height: Int, full: Int) {
        val normal = normalHeight()
        val way = if (full > normal) Math.min(1f, Math.max(0f, (height - normal).toFloat() / (full - normal))) else 0f
        val params = tray.layoutParams as LinearLayout.LayoutParams
        val margin = -(rowSpace() * way).toInt()
        chat?.let { cutOff(it, height, -margin) }
        if (params.height == height && params.topMargin == margin) return
        params.height = height
        params.topMargin = margin
        tray.layoutParams = params
        resized(height - tray.height)
    }

    private fun stopMoving() {
        val moving = animation ?: return
        // First, so its end does nothing.
        animation = null
        moving.cancel()
    }

    /** Null when there's nowhere to go, like in landscape. */
    private fun open(): Chat? {
        chat?.let { return it }
        val found = findChat() ?: return null
        if (fullHeight(found) < normalHeight() + ThemeUi.dp(context, LEAST_GAIN)) return null
        found.hold()
        found.page.addOnLayoutChangeListener(follow)
        chat = found
        return found
    }

    /** Back to the normal height at once, with the chat as it was. */
    fun reset() {
        stopMoving()
        expanded = false
        dragging = false
        tray.translationY = 0f
        val open = chat ?: return
        chat = null
        open.page.removeOnLayoutChangeListener(follow)
        open.release()
        row()?.clipBounds = null
        val params = tray.layoutParams as LinearLayout.LayoutParams
        params.height = normalHeight()
        params.topMargin = 0
        tray.layoutParams = params
        resized(params.height - tray.height)
    }

    // endregion

    // region moving

    private fun moveTo(height: Int, full: Int) {
        expanded = height == full
        animate(tray.layoutParams.height, height, { setHeight(it, full) }) { if (!expanded) reset() }
    }

    private fun slideAway() {
        animate(tray.translationY.toInt(), tray.height, { tray.translationY = it.toFloat() }) {
            hide()
            // For when Discord didn't hide it after all.
            reset()
        }
    }

    private fun animate(from: Int, to: Int, step: (Int) -> Unit, done: () -> Unit) {
        stopMoving()
        val move = ValueAnimator.ofInt(from, to)
        move.duration = DURATION
        move.interpolator = DecelerateInterpolator()
        move.addUpdateListener { if (animation === move) step(move.animatedValue as Int) }
        move.addListener(
            object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(ended: Animator) {
                    // Another one, or a finger, took over.
                    if (animation !== move) return
                    // With Android's animations off, there may not have been any step.
                    step(to)
                    animation = null
                    done()
                }
            },
        )
        animation = move
        move.start()
    }

    override fun performClick(): Boolean {
        super.performClick()
        val open = open() ?: return true
        val full = fullHeight(open)
        moveTo(if (expanded) normalHeight() else full, full)
        return true
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // Or a slanted drag would open the channel list.
                parent?.requestDisallowInterceptTouchEvent(true)
                touchedAt = event.rawY
                dragging = false
                startTracking()
            }
            MotionEvent.ACTION_MOVE -> {
                track(event)
                if (!dragging) {
                    if (Math.abs(event.rawY - touchedAt) < slop) return true
                    grab(event.rawY)
                }
                dragTo(event.rawY)
            }
            MotionEvent.ACTION_UP -> {
                if (!dragging) performClick()
                release()
            }
            MotionEvent.ACTION_CANCEL -> release()
        }
        return true
    }

    // The same for a drag that starts anywhere else in the panel ([PanelTouches]).

    /** Also while it's still on its way there. */
    val isExpanded: Boolean get() = expanded

    fun canGrow(): Boolean =
        chat != null || findChat()?.let { fullHeight(it) >= normalHeight() + ThemeUi.dp(context, LEAST_GAIN) } == true

    fun startTracking() {
        speed?.recycle()
        speed = VelocityTracker.obtain()
    }

    fun stopTracking() {
        speed?.recycle()
        speed = null
    }

    /** The panel follows the finger from [y] on the screen on. */
    fun grab(y: Float) {
        dragging = true
        stopMoving()
        touchedAt = y
        startHeight = tray.layoutParams.height - tray.translationY.toInt()
    }

    /** Whether the finger went further up than the panel can, which is already there. */
    fun dragTo(y: Float): Boolean {
        val wanted = startHeight - (y - touchedAt).toInt()
        drag(wanted)
        val most = tray.layoutParams.height
        return wanted > most && tray.height == most && (chat?.let { most >= fullHeight(it) } ?: true)
    }

    /** The drag goes on without the panel, which is as big as it gets. */
    fun settle() {
        dragging = false
        expanded = chat != null
    }

    fun release() {
        if (dragging) letGo()
        dragging = false
        stopTracking()
    }

    /** By where the finger is on the screen, since this view moves with it. */
    fun track(event: MotionEvent) {
        val onScreen = MotionEvent.obtain(event)
        onScreen.setLocation(event.rawX, event.rawY)
        speed?.addMovement(onScreen)
        onScreen.recycle()
    }

    private fun drag(height: Int) {
        val normal = normalHeight()
        val open = if (height > normal) open() else chat
        if (open != null) {
            val full = fullHeight(open)
            setHeight(Math.min(full, Math.max(normal, height)), full)
        }
        // Below its normal height it slides away whole, which needs no layout.
        tray.translationY = Math.max(0, normal - height).toFloat()
    }

    private fun letGo() {
        speed?.computeCurrentVelocity(1000)
        val down = speed?.yVelocity ?: 0f
        val normal = normalHeight()
        val lowered = tray.translationY
        if (lowered > 0) {
            if (down > fling || (down > -fling && lowered > normal * CLOSES_AT)) return slideAway()
            expanded = false
            return animate(lowered.toInt(), 0, { tray.translationY = it.toFloat() }) { reset() }
        }
        val open = chat ?: return
        val full = fullHeight(open)
        val up = if (Math.abs(down) > fling) down < 0 else tray.layoutParams.height > (normal + full) / 2
        moveTo(if (up) full else normal, full)
    }

    // endregion

    /** Also runs when the panel around it is hidden: the next time it opens at its normal height. */
    override fun onVisibilityChanged(changed: View, visibility: Int) {
        super.onVisibilityChanged(changed, visibility)
        @Suppress("SENSELESS_COMPARISON")
        if (visibility != VISIBLE && tray != null) reset()
    }

    override fun onDraw(canvas: Canvas) {
        bar.setBounds(0, 0, width, height)
        bar.draw(canvas)
    }

    private companion object {
        const val DURATION = 200L

        /** How much taller, in dp, the panel has to get for it to be worth expanding. */
        const val LEAST_GAIN = 48

        /** The part of its height it's dragged down by to close. */
        const val CLOSES_AT = 0.35f
    }
}
