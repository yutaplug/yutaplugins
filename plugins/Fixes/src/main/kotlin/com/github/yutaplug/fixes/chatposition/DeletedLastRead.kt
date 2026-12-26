package com.github.yutaplug.fixes.chatposition

import com.aliucord.patcher.PreHook
import com.discord.models.application.Unread
import com.discord.models.message.Message
import com.github.yutaplug.fixes.FixPatcher

/**
 * Discord counts a channel's unread messages back to the last one read, and puts the "New messages" line after it. When
 * that message was deleted, like a bot's that it posts again and again, it's never found: every loaded message counts
 * ("50+ new messages") and there's no line. Here the newest message left from before it takes its place.
 */
internal object DeletedLastRead {
    fun patch(patcher: FixPatcher) {
        // Makes the open channel's unread state each time its loaded messages change.
        val type = Class.forName("com.discord.stores.StoreReadStates\$computeUnreadMarker\$4\$1")
        val markerField = type.getDeclaredField("\$marker").apply { isAccessible = true }
        patcher.patch(
            type.declaredMethods.first { it.name == "call" && it.returnType == Any::class.java },
            PreHook { call ->
                val marker = markerField.get(call.thisObject) as Unread.Marker
                val read = marker.messageId ?: return@PreHook
                @Suppress("UNCHECKED_CAST")
                val messages = call.args[0] as List<Message>
                val instead = standIn(messages.size, read) { messages[it].id }
                if (instead != 0L) call.result = Unread(Unread.Marker(marker.channelId, instead), messages)
            },
        )
    }

    /**
     * The message to count from instead of [read], out of [size] loaded ones, oldest first; 0 to leave it. That's when
     * it's there, when nothing from before it is loaded, and when nothing after it is: then an older part of the chat
     * may be loaded, which says nothing about what's unread.
     */
    inline fun standIn(size: Int, read: Long, idAt: (Int) -> Long): Long {
        if (read <= 0L) return 0L
        var i = size - 1
        while (i >= 0) {
            val id = idAt(i)
            if (id <= read) return if (id == read || i == size - 1) 0L else id
            i--
        }
        return 0L
    }
}
