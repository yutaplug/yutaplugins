package com.github.yutaplug.fixes.nocopyembeds

import android.content.Context
import android.view.View
import com.aliucord.patcher.InsteadHook
import com.github.yutaplug.fixes.Fix

/**
 * Holding an embed's text (a link preview's title, description or fields) no longer copies it. Each of those texts
 * gets a long-press listener that copies it and doesn't consume the press (`WidgetChatListAdapterItemEmbed$1$1`, jadx's
 * `View$OnLongClickListenerC02361`); it now only doesn't consume the press, so holding still does what it did otherwise.
 */
internal class NoCopyEmbedsFix :
    Fix(
        "NoCopyEmbeds",
        "No embed copying",
        "Holding the text of an embed (like a link preview) no longer copies it to the clipboard.",
    ) {
    override fun start(context: Context) {
        val listener = Class.forName("com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemEmbed\$1\$1")
        patcher.patch(listener.getDeclaredMethod("onLongClick", View::class.java), InsteadHook { false })
    }

    override fun stop(context: Context) {}
}
