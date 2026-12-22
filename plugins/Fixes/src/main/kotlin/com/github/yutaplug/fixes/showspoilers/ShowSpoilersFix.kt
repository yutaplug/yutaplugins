package com.github.yutaplug.fixes.showspoilers

import android.content.Context
import com.aliucord.patcher.PreHook
import com.discord.stores.StoreMessageState
import com.discord.utilities.textprocessing.MessagePreprocessor
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.github.yutaplug.fixes.Fix

/**
 * Shows every spoiler as if it had been tapped already.
 *
 * Discord keeps what was tapped per message ([StoreMessageState.State]), and passes it on when it makes a message's
 * attachment and embed rows, and when it works out which parts of a text are hidden. Both get "everything" here. What
 * was really tapped isn't touched, so turning this off hides the other spoilers again.
 */
internal class ShowSpoilersFix :
    Fix(
        "AutoShowSpoilers",
        "Show spoilers",
        "Shows spoilers right away, without tapping them: text, images, videos and embeds.",
    ) {
    /**
     * Every attachment and embed of a message, by its place in it (from 0, embeds after attachments). One object for all
     * messages, so Discord sees the rows as unchanged when it makes them again. It has no text spoilers: Discord looks each
     * one up in the message, which fails for those it doesn't have. [everyText] covers the text.
     */
    private val everyMedia by lazy {
        val shown = HashMap<Int, Set<String>>()
        var place = 0
        while (place < MOST_MEDIA) shown[place++] = emptySet()
        StoreMessageState.State(emptySet(), shown)
    }

    private val shownTexts by lazy {
        MessagePreprocessor::class.java.getDeclaredField("visibleSpoilerNodeIndices").apply { isAccessible = true }
    }

    override fun start(context: Context) {
        patcher.patch(
            ChatListEntry.Companion::class.java.declaredMethods.first { it.name == "createEmbedEntries" },
            PreHook { call -> call.args[1] = everyMedia },
        )
        // Runs once per text, before its spoilers are looked at.
        patcher.patch(
            MessagePreprocessor::class.java.getDeclaredMethod("process", Collection::class.java),
            PreHook { call -> shownTexts.set(call.thisObject, everyText) },
        )
    }

    override fun stop(context: Context) {}

    private companion object {
        /** More than the attachments and embeds a message can have. */
        const val MOST_MEDIA = 64

        /** Says yes for any spoiler's place in its text, the only thing Discord asks it. */
        val everyText = object : java.util.AbstractList<Int>() {
            override val size get() = Integer.MAX_VALUE

            override fun get(index: Int) = index

            override fun contains(element: Int) = true
        }
    }
}
