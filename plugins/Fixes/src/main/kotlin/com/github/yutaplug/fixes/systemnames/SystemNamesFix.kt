package com.github.yutaplug.fixes.systemnames

import android.content.Context
import android.text.SpannableStringBuilder
import android.text.Spanned
import com.aliucord.patcher.Hook
import com.discord.models.message.Message
import com.discord.utilities.spans.ClickableSpan
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemSystemMessage
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.discord.widgets.chat.list.entries.MessageEntry
import com.github.yutaplug.fixes.Fix

/**
 * The names in system messages ("... joined the server", "... added ... to the group") open the person's profile.
 * 126.21 only colors them, and a tap goes to the whole message: a mention for joins, the pins, the thread, or nothing.
 * The rest of the message still does that.
 */
internal class SystemNamesFix :
    Fix(
        "systemNames",
        "Names in system messages",
        "Tap a name in the messages about people joining a server, being added to or leaving a group, boosts, pins, " +
            "threads and channel changes to open their profile. Tapping the rest of the message does what it did before.",
    ) {
    override fun start(context: Context) {
        patcher.patch(
            WidgetChatListAdapterItemSystemMessage::class.java.getDeclaredMethod(
                "onConfigure",
                Int::class.javaPrimitiveType,
                ChatListEntry::class.java,
            ),
            Hook { call ->
                val message = (call.args[1] as? MessageEntry ?: return@Hook).message
                try {
                    linkNames(call.thisObject as WidgetChatListAdapterItemSystemMessage, message)
                } catch (e: Throwable) {
                    logger.error("Couldn't make a system message's names tappable", e)
                }
            },
        )
    }

    override fun stop(context: Context) {}

    private fun linkNames(item: WidgetChatListAdapterItemSystemMessage, message: Message) {
        val view = WidgetChatListAdapterItemSystemMessage.`access$getBinding$p`(item).h
        val shown = view.text
        val names = SystemMessageNames.find(message, shown, view.context)
        if (names.isEmpty()) return
        val text = SpannableStringBuilder(shown)
        for (name in names) {
            text.setSpan(profileTap(item, message.channelId, name.user.id), name.start, name.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        view.text = text
    }

    private fun profileTap(item: WidgetChatListAdapterItemSystemMessage, channelId: Long, userId: Long) = ClickableSpan(
        // No color of its own: the name keeps its role color.
        null,
        false,
        {
            // Tappable text takes the whole touch, so the message's menu has to be opened from here.
            item.itemView.performLongClick()
            kotlin.Unit.a
        },
        {
            val adapter = WidgetChatListAdapterItemSystemMessage.`access$getAdapter$p`(item)
            adapter.eventHandler.onUserMentionClicked(userId, channelId, adapter.data.guildId)
            kotlin.Unit.a
        },
    )
}
