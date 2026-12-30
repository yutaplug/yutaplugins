package com.github.yutaplug.fixes.changelogs

import android.content.Context
import android.text.Spannable
import android.text.Spanned
import com.discord.utilities.spans.VerticalPaddingSpan
import com.github.yutaplug.fixes.ThemeUi

/**
 * Leaves some space above each version of a changelog, and above each group of Fixes' ("**Backports:**"). Discord's
 * parser makes one line break of any number of blank lines, so they can't be in the changelog itself.
 */
internal object ChangelogGaps {
    class Gap(val start: Int, val end: Int, val isVersion: Boolean)

    /** About a line, which Discord has above other headers. */
    fun aboveVersion(context: Context): Int = size(context, "markdown_header_1_top_padding", 20)

    /** A bit less, so that a version still stands apart from the groups in it. */
    private fun aboveGroup(context: Context): Int = size(context, "markdown_header_1_changelog_special_top_padding", 16)

    private fun size(context: Context, name: String, fallback: Int): Int {
        val id = ThemeUi.resourceId(name, "dimen")
        return if (id == 0) ThemeUi.dp(context, fallback) else context.resources.getDimensionPixelSize(id)
    }

    /** [versions] are the places in [text] where the lines with a version start. */
    fun add(context: Context, text: Spannable, versions: Set<Int>) {
        for (gap in find(text.toString(), versions)) {
            // One for each line: it remembers the line's height.
            val space = VerticalPaddingSpan(if (gap.isVersion) aboveVersion(context) else aboveGroup(context), 0)
            text.setSpan(space, gap.start, gap.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    /** The lines of [text] to leave space above: not the first one, nor a version's first group. */
    fun find(text: String, versions: Set<Int>): List<Gap> {
        val gaps = ArrayList<Gap>()
        var afterVersion = false
        var start = 0
        while (start < text.length) {
            val newline = text.indexOf('\n', start)
            val end = if (newline < 0) text.length else newline
            val isVersion = start in versions
            if (start > 0 && end > start) {
                val isGroup = !afterVersion && ChangelogColors.partOf(text.substring(start, end).trim()) == ChangelogColors.Part.HEADING
                if (isVersion || isGroup) gaps.add(Gap(start, end, isVersion))
            }
            afterVersion = isVersion
            start = end + 1
        }
        return gaps
    }
}
