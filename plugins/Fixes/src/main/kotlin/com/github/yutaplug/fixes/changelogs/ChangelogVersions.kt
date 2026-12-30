package com.github.yutaplug.fixes.changelogs

import android.text.Spannable
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.text.style.TextAppearanceSpan
import java.util.regex.Pattern

/**
 * Makes the version numbers in a changelog's headers bigger. Discord draws headers nearly as small as the text, so the
 * versions were hard to tell from what's in them.
 */
internal object ChangelogVersions {
    private const val SIZE = 1.4f

    /** "1.2.56", "v1.2.56" or "Fixes 1.2.56", with or without more after it, like its release date. */
    private val VERSION = Pattern.compile("^(?:\\S+ )?v?\\d+(?:\\.\\d+)+(?=\\s|$)")

    /** Where the version that [header] starts with ends, or 0 when it doesn't start with one. */
    fun endIn(header: CharSequence): Int {
        val match = VERSION.matcher(header)
        return if (match.find()) match.end() else 0
    }

    /** Where in [text] the headers that start with a version are. */
    fun placesIn(text: Spanned): Set<Int> {
        val places = HashSet<Int>()
        for (span in text.getSpans(0, text.length, TextAppearanceSpan::class.java)) {
            val start = text.getSpanStart(span)
            if (endIn(text.subSequence(start, text.getSpanEnd(span))) > 0) places.add(start)
        }
        return places
    }

    fun enlarge(text: Spannable) {
        // Only headers have these spans.
        for (span in text.getSpans(0, text.length, TextAppearanceSpan::class.java)) {
            val start = text.getSpanStart(span)
            val length = endIn(text.subSequence(start, text.getSpanEnd(span)))
            // Set after the header's own size, so it's multiplied.
            if (length > 0) text.setSpan(RelativeSizeSpan(SIZE), start, start + length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
}
