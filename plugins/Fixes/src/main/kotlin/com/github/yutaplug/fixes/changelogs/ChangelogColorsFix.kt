package com.github.yutaplug.fixes.changelogs

import android.content.Context
import android.text.Spannable
import com.aliucord.patcher.Hook
import com.discord.widgets.changelog.ChangeLogParser
import com.github.yutaplug.fixes.Fix

/** Colors Fixes' changelog ([ChangelogColors]) on Discord's changelog screen, whoever opens it. */
internal class ChangelogColorsFix :
    Fix(
        "ChangelogColors",
        "Changelog colors",
        "Fixes' changelog has the names of its groups, and the plugins a new option replaces, in color instead of bold.",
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
                        ChangelogColors.apply(call.args[0] as Context, text)
                    } catch (e: Throwable) {
                        logger.error("Couldn't color a changelog", e)
                    }
                },
            )
        }
    }

    override fun stop(context: Context) {}
}
