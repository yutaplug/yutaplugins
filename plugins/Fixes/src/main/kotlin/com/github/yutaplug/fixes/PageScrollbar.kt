package com.github.yutaplug.fixes

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import androidx.core.widget.NestedScrollView

/**
 * A scrollbar at the edge of a settings page, always there while the page is longer than the screen. Drawn by hand:
 * Discord's pages are made without Android's, and before Android 10 one added later has no thumb to show.
 */
internal class PageScrollbar(private val scroller: NestedScrollView, private val content: View) {
    private val context = scroller.context
    private val width = ThemeUi.dp(context, 4)
    private val gap = ThemeUi.dp(context, 2)
    private val shortest = ThemeUi.dp(context, 32)
    private val thumb = GradientDrawable().apply {
        cornerRadius = width / 2f
        setColor((ThemeUi.color(context, "colorInteractiveNormal", Color.GRAY) and 0xFFFFFF) or (0x80 shl 24))
    }
    private val resized = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> place() }

    init {
        scroller.overlay.add(thumb)
        scroller.setOnScrollChangeListener(
            object : NestedScrollView.OnScrollChangeListener {
                override fun onScrollChange(v: NestedScrollView, x: Int, y: Int, oldX: Int, oldY: Int) = place()
            },
        )
        // The page's length changes with its tabs and searches, the screen's with rotation and the keyboard.
        content.addOnLayoutChangeListener(resized)
        scroller.addOnLayoutChangeListener(resized)
        place()
    }

    private fun place() {
        val screen = scroller.height
        val hidden = content.height + scroller.paddingTop + scroller.paddingBottom - screen
        if (screen <= 0 || hidden <= 0) {
            thumb.setBounds(0, 0, 0, 0)
        } else {
            val length = Math.max(shortest, (screen.toLong() * screen / (screen + hidden)).toInt())
            // The overlay scrolls with the page, so the thumb is placed from the part of it on screen.
            val scrolled = Math.max(0, Math.min(hidden, scroller.scrollY))
            val top = scroller.scrollY + ((screen - length).toLong() * scrolled / hidden).toInt()
            val right = scroller.width - gap
            thumb.setBounds(right - width, top, right, top + length)
        }
        scroller.invalidate()
    }

    fun remove() {
        scroller.overlay.remove(thumb)
        content.removeOnLayoutChangeListener(resized)
        scroller.removeOnLayoutChangeListener(resized)
    }
}
