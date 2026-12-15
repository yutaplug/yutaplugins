package com.github.yutaplug.fixes.layout

import android.content.Context
import com.aliucord.patcher.PreHook
import com.discord.api.message.MessageTypes
import com.discord.models.message.Message
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.discord.widgets.chat.list.entries.MessageEntry
import com.discord.widgets.chat.list.entries.NewMessagesEntry
import com.discord.widgets.chat.list.entries.ReactionsEntry
import com.discord.widgets.chat.list.entries.TimestampEntry
import com.discord.widgets.chat.list.model.WidgetChatListModelMessages
import com.github.yutaplug.fixes.Fix

/**
 * Takes the messages calls leave in DMs and group DMs out of the chat's finished list. A call that's still going keeps
 * its message, since that's where it's joined from; Discord updates the message when the call ends, which makes the
 * list again without it.
 */
internal class HideCallLogsFix :
    Fix(
        "HideCallLogs",
        "Hide call logs",
        "Hides the messages about ended and missed calls in DMs and group DMs. A call that's still going keeps its " +
            "message, so you can join it.",
    ) {
    override fun start(context: Context) {
        val constructor = WidgetChatListModelMessages::class.java.declaredConstructors.first {
            it.parameterTypes.firstOrNull() == List::class.java
        }
        patcher.patch(
            constructor,
            PreHook { call ->
                val entries = call.args[0] as? List<*> ?: return@PreHook
                if (entries.any { isCallLog(it) }) call.args[0] = withoutCallLogs(entries)
            },
        )
    }

    override fun stop(context: Context) {}

    /**
     * [entries] goes from the newest to the oldest, so a date or "new messages" line comes after the messages shown
     * under it. Lines left with nothing under them go too, or a DM with many calls would be a stack of dates.
     */
    private fun withoutCallLogs(entries: List<*>): List<*> {
        val kept = ArrayList<Any?>(entries.size)
        var dayHasMessages = false
        var anyMessages = false
        for (entry in entries) {
            if (isCallLog(entry)) continue
            when (entry) {
                is TimestampEntry -> {
                    if (!dayHasMessages) continue
                    dayHasMessages = false
                }
                is NewMessagesEntry -> if (!anyMessages) continue
                is ChatListEntry -> {
                    dayHasMessages = true
                    anyMessages = true
                }
            }
            kept.add(entry)
        }
        return kept
    }

    private fun isCallLog(entry: Any?): Boolean = when (entry) {
        is MessageEntry -> isEndedCall(entry.message)
        is ReactionsEntry -> isEndedCall(entry.message)
        else -> false
    }

    private fun isEndedCall(message: Message): Boolean {
        if (message.type != MessageTypes.CALL) return false
        // No call details at all: Discord shows it as an ended call too.
        val details = message.call ?: return true
        // When it ended.
        return details.a() != null
    }
}
