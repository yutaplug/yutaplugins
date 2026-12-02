package com.github.yutaplug.fixes.silenttyping

import android.content.Context
import com.aliucord.patcher.InsteadHook
import com.discord.stores.StoreUserTyping
import com.github.yutaplug.fixes.Fix

/**
 * Others don't see "… is typing" while you type. The chat box tells Discord you're typing through
 * `StoreUserTyping.setUserTyping(channelId)` (a POST to `/channels/{id}/typing`), its only sender; it does nothing.
 */
internal class SilentTypingFix :
    Fix(
        "BetterSilentTyping",
        "Silent typing",
        "Others don't see that you're typing.",
    ) {
    override val alsoReplaces get() = listOf("BestSilentTyping")

    override fun start(context: Context) {
        patcher.patch(
            StoreUserTyping::class.java.getDeclaredMethod("setUserTyping", java.lang.Long.TYPE),
            InsteadHook { null },
        )
    }

    override fun stop(context: Context) {}
}
