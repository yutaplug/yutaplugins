package com.github.yutaplug.fixes.changelogs

import android.content.Context
import android.graphics.Typeface
import android.text.Spannable
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import com.github.yutaplug.fixes.ThemeUi

/**
 * Shows the bold parts of Fixes' changelog in a color instead: the headings ("**Backports:**") and what a new option
 * replaces ("**(replaces X)**"). They stay marked as bold in the text itself, which the website and older versions read.
 * Other bold text, like in other plugins' changelogs, is left alone.
 */
internal object ChangelogColors {
    enum class Part { HEADING, REPLACES }

    private val HEADINGS = setOf("Essential:", "Backports:", "Other:", "Layout:", "Logs:", "Fixes:")

    fun partOf(bold: String): Part? = when {
        bold in HEADINGS -> Part.HEADING
        bold.startsWith("(replaces ") && bold.endsWith(")") -> Part.REPLACES
        else -> null
    }

    fun apply(context: Context, text: Spannable) {
        for (span in text.getSpans(0, text.length, StyleSpan::class.java)) {
            if (span.style != Typeface.BOLD) continue
            val start = text.getSpanStart(span)
            val end = text.getSpanEnd(span)
            val color = when (partOf(text.subSequence(start, end).toString().trim()) ?: continue) {
                Part.HEADING -> ThemeUi.color(context, "colorTextLink", BLUE)
                Part.REPLACES -> GREEN
            }
            text.removeSpan(span)
            text.setSpan(ForegroundColorSpan(color), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    /** Discord's `link` and `status_green_600`. */
    private const val BLUE = 0xFF00B0F4.toInt()
    private const val GREEN = 0xFF3BA55C.toInt()
}
