package com.github.yutaplug.fixes.taptargets

import android.content.Context
import android.text.Layout
import android.text.Spanned
import android.text.style.ClickableSpan
import android.view.MotionEvent
import android.widget.TextView
import com.aliucord.patcher.InsteadHook
import com.discord.utilities.view.text.LinkifiedTextView
import com.github.yutaplug.fixes.Fix

/**
 * Tapping an emoji (or a link, mention) in a message could open the one after it. Discord finds what was tapped
 * from the character offset nearest the finger (`Layout.getOffsetForHorizontal`), which on the right half of an
 * emoji is the offset after it, where the next emoji starts, and asks for the spans touching that offset: both.
 * So every tap target reached half an emoji too far left.
 *
 * `LinkifiedTextView.ClickableSpanOnTouchListener.getTouchedClickableSpans` (private, but too long for ART to inline
 * into its one caller) is answered here with the spans whose drawn part of the tapped line holds the finger.
 */
internal class TapTargetsFix :
    Fix(
        "TapTargets",
        "Tapping emojis and links",
        "Fixes tapping an emoji, link or mention in a message opening the one next to it: the spot you tap was " +
            "taken as half an emoji further right.",
    ) {
    override fun start(context: Context) {
        patcher.patch(
            LinkifiedTextView.ClickableSpanOnTouchListener::class.java.getDeclaredMethod(
                "getTouchedClickableSpans",
                TextView::class.java,
                MotionEvent::class.java,
            ),
            InsteadHook { call -> touched(call.args[0] as TextView, call.args[1] as MotionEvent) },
        )
    }

    override fun stop(context: Context) {}

    private fun touched(view: TextView, event: MotionEvent): Array<ClickableSpan> {
        val none = arrayOf<ClickableSpan>()
        val text = view.text as? Spanned ?: return none
        val layout = view.layout ?: return none
        val x = view.scrollX + event.x - view.totalPaddingLeft
        val y = view.scrollY + event.y.toInt() - view.totalPaddingTop
        val line = layout.getLineForVertical(y)
        // Beside the line's text: nothing (as before).
        if (x < layout.getLineLeft(line) || x > layout.getLineRight(line)) return none
        val lineStart = layout.getLineStart(line)
        val lineEnd = layout.getLineEnd(line)
        val found = ArrayList<ClickableSpan>()
        for (span in text.getSpans(lineStart, lineEnd, ClickableSpan::class.java)) {
            // The span's part on this line (a link can wrap onto several).
            val start = Math.max(text.getSpanStart(span), lineStart)
            val end = Math.min(text.getSpanEnd(span), lineEnd)
            if (start >= end) continue
            if (holds(layout, line, start, end, x)) found.add(span)
        }
        return found.toTypedArray()
    }

    /** Whether [x] is over the characters [start] to [end] of [line], in either writing direction. */
    private fun holds(layout: Layout, line: Int, start: Int, end: Int, x: Float): Boolean {
        val from = layout.getPrimaryHorizontal(start)
        // At the line's end, getPrimaryHorizontal can give the next line's start: the line's own edge instead.
        val to = if (end >= layout.getLineEnd(line)) {
            if (layout.getParagraphDirection(line) == Layout.DIR_RIGHT_TO_LEFT) layout.getLineLeft(line) else layout.getLineRight(line)
        } else {
            layout.getPrimaryHorizontal(end)
        }
        return x >= Math.min(from, to) && x <= Math.max(from, to)
    }
}
