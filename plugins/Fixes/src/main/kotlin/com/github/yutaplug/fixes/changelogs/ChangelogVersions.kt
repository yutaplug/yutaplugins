package com.github.yutaplug.fixes.changelogs

import android.text.Spanned
import android.text.style.TextAppearanceSpan
import java.util.regex.Pattern

/** Finds the versions in a changelog's headers, for the space above them ([ChangelogGaps]). */
internal object ChangelogVersions {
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
}
