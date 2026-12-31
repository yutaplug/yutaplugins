package com.github.yutaplug.fixes.changelogs

import android.content.Context
import android.text.Spannable
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import com.aliucord.patcher.Hook
import com.discord.widgets.changelog.ChangeLogParser
import com.github.yutaplug.fixes.Fix

/** Makes the versions in changelogs' headers bigger, as Discord draws headers nearly as small as the text. */
internal class BigVersionsFix :
    Fix(
        "BigChangelogVersions",
        "Bigger version numbers",
        "Makes the version numbers in changelogs bigger, so it's easier to see where each version starts.",
    ) {
    override fun start(context: Context) {
        // Runs once for each part of a changelog that's shown.
        for (method in ChangeLogParser::class.java.declaredMethods) {
            if (method.name != "parse") continue
            patcher.patch(
                method,
                Hook { call ->
                    val text = call.result as? Spannable ?: return@Hook
                    try {
                        enlarge(text)
                    } catch (e: Throwable) {
                        logger.error("Couldn't make a changelog's versions bigger", e)
                    }
                },
            )
        }
    }

    override fun stop(context: Context) {}

    private fun enlarge(text: Spannable) {
        for (start in ChangelogVersions.placesIn(text)) {
            val length = ChangelogVersions.endIn(text.subSequence(start, text.length))
            // Set after the header's own size, so it's multiplied.
            text.setSpan(RelativeSizeSpan(SIZE), start, start + length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private companion object {
        const val SIZE = 1.4f
    }
}
