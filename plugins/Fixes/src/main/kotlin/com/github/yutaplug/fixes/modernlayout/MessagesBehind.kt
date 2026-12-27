package com.github.yutaplug.fixes.modernlayout

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Shader
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.recyclerview.widget.RecyclerView
import com.github.yutaplug.fixes.ThemeUi

/**
 * Lets the messages go on behind the chat box's card ([bar]), like in newer Discord, instead of ending above it. The
 * list reaches down to the middle of the card, with as much room under its last message, so that one stays where it
 * was. Next to the card the messages fade out.
 */
internal class MessagesBehind private constructor(
    private val box: LinearLayout,
    bar: View,
    color: Int,
    private val page: ConstraintLayout,
    private val place: View,
    private val list: RecyclerView,
) {
    private val backBefore: Drawable? = box.background
    private val endBefore = (place.layoutParams as ConstraintLayout.LayoutParams).bottomToTop
    private val clippedBefore = list.clipToPadding
    private val reach = ThemeUi.dp(box.context, GAP) + ThemeUi.dp(box.context, FADE)
    private val back = AroundCard(bar, color, ThemeUi.dp(box.context, GAP), ThemeUi.dp(box.context, FADE))

    /** Where the list ends while it reaches behind the card. */
    private val end = View(box.context)
    private var reaching = false
    private var stopped = false

    /** The line over the chat box (who's typing, slowmode), in a fragment of its own. */
    private var line: View? = null

    /** Whatever shows or hides on the page lays it out again, so this also runs then. */
    private val follow = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
        // The messages have already faded out into the line.
        val typing = line ?: page.findViewById<View>(ThemeUi.resourceId("chat_overlay_typing", "id"))?.also { line = it }
        back.solid = typing?.visibility == View.VISIBLE
        // Not in the middle of a layout.
        if (reaching != isBoxShown()) page.post { if (!stopped) setReaching(isBoxShown()) }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun start() {
        box.background = back
        // Or a tap on the card, next to its buttons, would reach the message behind it.
        box.setOnTouchListener { _, _ -> true }
        end.id = View.generateViewId()
        page.addView(
            end,
            ConstraintLayout.LayoutParams(1, 1).apply {
                startToStart = ConstraintLayout.LayoutParams.PARENT_ID
                topToTop = endBefore
                topMargin = reach
            },
        )
        list.clipToPadding = false
        setReaching(isBoxShown())
        page.addOnLayoutChangeListener(follow)
    }

    fun undo() {
        stopped = true
        page.removeOnLayoutChangeListener(follow)
        setReaching(false)
        page.removeView(end)
        list.clipToPadding = clippedBefore
        box.setOnTouchListener(null)
        box.background = backBefore
    }

    /** Not while the server's rules or a timeout take its place: those have nothing solid behind them. */
    private fun isBoxShown(): Boolean {
        var view: View = box
        while (view !== page) {
            if (view.visibility != View.VISIBLE) return false
            view = view.parent as? View ?: return false
        }
        return true
    }

    private fun setReaching(on: Boolean) {
        if (reaching == on) return
        reaching = on
        val params = place.layoutParams as ConstraintLayout.LayoutParams
        params.bottomToTop = if (on) end.id else endBefore
        place.layoutParams = params
        val room = list.paddingBottom + if (on) reach else -reach
        list.setPadding(list.paddingLeft, list.paddingTop, list.paddingRight, room)
    }

    /** The chat's color, but for what's next to the upper half of the card. */
    private class AroundCard(
        private val card: View,
        private val color: Int,
        /** Over the card. With more than that, there are attachments, which need the color behind them. */
        private val gap: Int,
        private val length: Int,
    ) : Drawable() {
        var solid = false
            set(value) {
                if (field == value) return
                field = value
                invalidateSelf()
            }

        private val paint = Paint(Paint.DITHER_FLAG)
        private var fadesFrom = -1
        private var fade: Shader? = null

        override fun draw(canvas: Canvas) {
            val top = bounds.top + card.top
            paint.color = color
            if (solid || card.top > gap) {
                paint.shader = null
            } else {
                if (fade == null || fadesFrom != top) {
                    fadesFrom = top
                    val from = top.toFloat()
                    fade = LinearGradient(0f, from, 0f, from + length, color and 0xFFFFFF, color, Shader.TileMode.CLAMP)
                }
                paint.shader = fade
            }
            canvas.drawRect(bounds, paint)
        }

        override fun setAlpha(alpha: Int) {}

        override fun setColorFilter(filter: ColorFilter?) {}

        @Suppress("OVERRIDE_DEPRECATION")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    companion object {
        /** Between the last message and the card, in dp: the card's margin. */
        const val GAP = 4

        /** Half the card's height, in dp. */
        private const val FADE = 28

        /** The one color behind the card, or null with a see-through theme or a picture. */
        fun colorBehind(bar: View): Int? =
            ((bar.parent as? View)?.background as? ColorDrawable)?.color?.takeIf { it ushr 24 == 0xFF }

        /**
         * Null with a see-through theme, whose card couldn't hide the messages, and when the chat isn't laid out as
         * expected. Only works once [bar] is on the screen.
         */
        fun make(bar: View): MessagesBehind? {
            val color = colorBehind(bar) ?: return null
            val box = bar.parent as? LinearLayout ?: return null
            // What the page has the chat box in. Something with a color of its own would cover the messages anyway.
            var outer: View = box
            while (outer.parent !is ConstraintLayout) {
                outer = outer.parent as? ViewGroup ?: return null
                if (outer.background != null) return null
            }
            val page = outer.parent as ConstraintLayout
            // Not Utils.getResId: these are names of layouts too.
            val place = page.findViewById<View>(ThemeUi.resourceId("widget_chat_list", "id")) ?: return null
            val list = place.findViewById<View>(ThemeUi.resourceId("chat_list_recycler", "id")) as? RecyclerView ?: return null
            val params = place.layoutParams as? ConstraintLayout.LayoutParams ?: return null
            if (outer.id == View.NO_ID || params.bottomToTop != outer.id) return null
            return MessagesBehind(box, bar, color, page, place, list).also { it.start() }
        }
    }
}
