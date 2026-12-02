package com.github.yutaplug.fixes.hideblocked

import android.content.Context
import com.aliucord.patcher.PreHook
import com.discord.widgets.chat.list.entries.BlockedMessagesEntry
import com.discord.widgets.chat.list.model.WidgetChatListModelMessages
import com.github.yutaplug.fixes.Fix

/**
 * Messages from people you blocked leave no trace in the chat: no "N blocked messages" row. Discord gathers a run of
 * them into one `BlockedMessagesEntry`; it's taken out of the finished list when the chat's model is made (the small
 * method that adds it could be inlined by ART, so it isn't hooked).
 */
internal class HideBlockedMessagesFix :
    Fix(
        "HideBlockedMessages",
        "Hide blocked messages",
        "Removes the \"blocked messages\" rows from chats, so messages from people you blocked don't show at all.",
    ) {
    override fun start(context: Context) {
        val constructor = WidgetChatListModelMessages::class.java.declaredConstructors.first {
            it.parameterTypes.isNotEmpty() && it.parameterTypes[0] == List::class.java
        }
        patcher.patch(
            constructor,
            PreHook { call ->
                val items = call.args[0] as? List<*> ?: return@PreHook
                if (items.any { it is BlockedMessagesEntry }) call.args[0] = items.filter { it !is BlockedMessagesEntry }
            },
        )
    }

    override fun stop(context: Context) {}
}
