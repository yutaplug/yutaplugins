package com.github.yutaplug.fixes.markdown

import android.text.Spanned
import android.view.MotionEvent
import android.view.View
import android.widget.TextView
import java.lang.ref.WeakReference

/**
 * Taps on a code block's copy icon. The icon is drawn in the box's empty top right corner, and Discord's message text
 * (its LinkifiedTextView touch listener) only finds tappable spans under text, ignoring taps past a line's end: the
 * tap went to the message instead. [handle] runs before that listener and takes touches that start on an icon.
 */
internal object CodeCopyTouch {
    /** The icon being pressed: its text view and block, until the finger lifts. */
    private var pressed: WeakReference<TextView>? = null
    private var pressedBlock: CodeBoxSpan? = null

    /** True when the touch was on a copy icon and was handled (copied when the finger lifts on it). */
    fun handle(view: View, event: MotionEvent): Boolean {
        val text = view as? TextView ?: return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val block = blockAt(text, event) ?: return false
                pressed = WeakReference(text)
                pressedBlock = block
                return true
            }
            MotionEvent.ACTION_UP -> {
                val block = pressedBlock ?: return false
                val same = pressed?.get() === text
                clear()
                if (!same) return false
                if (blockAt(text, event) === block) block.copyText?.let { b.a.d.m.c(text.context, it, 0, 4) }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                val mine = pressedBlock != null && pressed?.get() === text
                clear()
                return mine
            }
            else -> return pressedBlock != null && pressed?.get() === text
        }
    }

    private fun clear() {
        pressed = null
        pressedBlock = null
    }

    /** The copyable block whose icon (with a margin around it, as it's small) is under the touch. */
    private fun blockAt(view: TextView, event: MotionEvent): CodeBoxSpan? {
        val text = view.text as? Spanned ?: return null
        val layout = view.layout ?: return null
        val x = event.x - view.totalPaddingLeft + view.scrollX
        val y = event.y - view.totalPaddingTop + view.scrollY
        for (block in text.getSpans(0, text.length, CodeBoxSpan::class.java)) {
            val icon = block.copyIcon ?: continue
            if (block.copyText == null) continue
            val line = layout.getLineForOffset(text.getSpanStart(block))
            // Where CodeBoxSpan draws it: the line's right edge (the layout's width) and top, inset.
            val right = layout.width - block.iconInset
            val top = layout.getLineTop(line) + block.iconInset
            val slop = block.iconInset
            if (x >= right - icon.bounds.width() - slop && x <= right + slop &&
                y >= top - slop && y <= top + icon.bounds.height() + slop
            ) {
                return block
            }
        }
        return null
    }
}
