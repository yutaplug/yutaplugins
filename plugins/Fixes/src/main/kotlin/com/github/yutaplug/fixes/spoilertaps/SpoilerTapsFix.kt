package com.github.yutaplug.fixes.spoilertaps

import android.content.Context
import com.aliucord.patcher.Hook
import com.discord.widgets.chat.pins.WidgetChannelPinnedMessages
import com.discord.widgets.search.results.WidgetSearchResults
import com.discord.widgets.user.WidgetUserMentions
import com.github.yutaplug.fixes.Fix

/**
 * Discord's chat rows only reveal a tapped spoiler where their list allows it (`isSpoilerClickAllowed`), and search, pins
 * and mentions never do: there the tap counts as one on the message, which jumps to it. Their rows are already made again
 * when a spoiler is revealed, so allowing it is all they need.
 *
 * Set on each list's data as Discord makes it, once per change of the list. The getter is too small to hook: Android can
 * put its code right into the rows' own.
 */
internal class SpoilerTapsFix :
    Fix(
        "SpoilerTaps",
        "Spoilers in search and pins",
        "Tapping a spoiler in search, in a channel's pins or in your mentions reveals it, like in chat, instead of " +
            "jumping to the message.",
    ) {
    override fun start(context: Context) {
        val lists = listOf(
            WidgetSearchResults.Model::class.java,
            WidgetChannelPinnedMessages.Model::class.java,
            WidgetUserMentions.Model::class.java,
        )
        for (list in lists) {
            val allowed = list.getDeclaredField("isSpoilerClickAllowed").apply { isAccessible = true }
            // The function that turns the messages into the list's rows. Its other `invoke` only calls this one.
            val make = Class.forName("${list.name}\$Companion\$get\$1\$1").declaredMethods
                .first { it.name == "invoke" && it.returnType == list }
            patcher.patch(make, Hook { call -> call.result?.let { allowed.setBoolean(it, true) } })
        }
    }

    override fun stop(context: Context) {}
}
