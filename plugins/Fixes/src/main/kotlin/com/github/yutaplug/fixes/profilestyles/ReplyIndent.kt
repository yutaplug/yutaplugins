package com.github.yutaplug.fixes.profilestyles

import android.text.Spannable
import android.text.Spanned
import android.text.style.LeadingMarginSpan
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.aliucord.Utils

/**
 * The line above a reply is two views on top of each other: the avatar, name and server tag, and the quoted text, whose
 * first line starts after them by an indent Discord measured with the name in its own font. A styled name has another
 * width, so the indent is measured again, or the text would run into the name or leave a gap.
 */
internal object ReplyIndent {
    val nameId by lazy { Utils.getResId("chat_list_adapter_item_text_decorator_reply_name", "id") }
    private val textId by lazy { Utils.getResId("chat_list_adapter_item_text_reply_content", "id") }

    /** After [name], the reply line's name, was drawn in another font. */
    fun fit(name: TextView) {
        val before = name.parent as? ViewGroup ?: return
        val line = (before.parent as? View)?.findViewById<TextView>(textId) ?: return
        val text = line.text as? Spannable ?: return
        val old = indentOf(text) ?: return
        before.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val width = before.measuredWidth
        // Measured outside the list's own layout pass, so it's asked for again.
        before.requestLayout()
        if (old.getLeadingMargin(true) == width) return
        text.removeSpan(old)
        text.setSpan(LeadingMarginSpan.Standard(width, 0), 0, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        // A text view doesn't lay its lines out again for a new indent, only when a setting like this one changes.
        // Setting the text again would do it too, but stops its emojis.
        val padded = line.includeFontPadding
        line.includeFontPadding = !padded
        line.includeFontPadding = padded
    }

    /** Discord's indent: over the whole text, for its first line only (Markdown's own are for every line). */
    private fun indentOf(text: Spannable): LeadingMarginSpan.Standard? {
        for (span in text.getSpans(0, text.length, LeadingMarginSpan.Standard::class.java)) {
            if (span.getLeadingMargin(false) == 0 && text.getSpanStart(span) == 0) return span
        }
        return null
    }
}
