package com.github.yutaplug.fixes.hideblocked

import android.content.Context
import com.aliucord.patcher.PreHook
import com.discord.widgets.chat.list.entries.BlockedMessagesEntry
import com.discord.widgets.chat.list.model.WidgetChatListModelMessages
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption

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
    private val alsoIgnored = FixOption(
        "hideIgnoredMessages",
        "Hide ignored messages too",
        "Messages from people you ignored in newer Discord don't show either. This app can't ignore people itself.",
        false,
    )

    override val fixOptions = listOf(alsoIgnored)

    private val ignored by lazy { IgnoredPeople(this) }

    override fun start(context: Context) {
        val constructor = WidgetChatListModelMessages::class.java.declaredConstructors.first {
            it.parameterTypes.isNotEmpty() && it.parameterTypes[0] == List::class.java
        }
        patcher.patch(
            constructor,
            PreHook { call ->
                val items = call.args[0] as? List<*> ?: return@PreHook
                if (items.any(::isHidden)) call.args[0] = items.filterNot(::isHidden)
            },
        )
        ignored.start(isOptionOn(alsoIgnored))
        ignored.refreshChat()
    }

    /**
     * An opened row stays, since its messages show and only a tap on it hides them again. Without the row, that's one
     * a jump opened (Reply previews' "Jump to blocked messages").
     */
    private fun isHidden(entry: Any?) = entry is BlockedMessagesEntry && !entry.isInExpandedBlockedMessageChunk

    override fun stop(context: Context) {
        ignored.stop()
        ignored.refreshChat()
    }

    override fun onOptionChanged(option: FixOption) = ignored.turn(isOptionOn(option))
}
