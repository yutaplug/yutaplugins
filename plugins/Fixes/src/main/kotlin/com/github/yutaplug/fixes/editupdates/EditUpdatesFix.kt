package com.github.yutaplug.fixes.editupdates

import android.content.Context
import com.aliucord.patcher.Hook
import com.discord.api.message.Message
import com.discord.stores.StoreMessagesHolder
import com.discord.stores.StoreStream
import com.github.yutaplug.fixes.Fix
import java.lang.reflect.Method
import java.util.TreeMap
import com.discord.models.message.Message as ChatMessage

/**
 * Edited messages that didn't change on screen until the app was restarted. Discord 126.21's message store
 * (StoreMessagesHolder.updateMessages) has two bugs with edits:
 * - In a channel opened at an older message (jumping to a pinned message, a search result or a reply), which Discord
 *   calls "detached", it ignores edits entirely.
 * - Everywhere else it saves the edit but never publishes it, so the chat only shows it once something else (a new
 *   message, a reaction) makes it refresh. In a quiet channel, that can be never.
 *
 * Edits are now applied in detached channels too and published straight away. Your own edits are also applied from
 * the server's reply to the edit itself, without waiting for the gateway's update event.
 */
internal class EditUpdatesFix :
    Fix(
        "FixEditUpdates",
        "Edited messages",
        "Shows edits to messages right away, including your own and in channels opened at an older message (like " +
            "a pinned message), instead of only after the chat refreshes or the app restarts.",
    ) {
    private val holderType = StoreMessagesHolder::class.java
    private val messagesField by lazy { holderType.getDeclaredField("messages").apply { isAccessible = true } }
    private val activeField by lazy { holderType.getDeclaredField("activeChannels").apply { isAccessible = true } }
    private val detachedField by lazy { holderType.getDeclaredField("detachedChannels").apply { isAccessible = true } }
    private val updatedField by lazy { holderType.getDeclaredField("updatedChannels").apply { isAccessible = true } }
    private val publish: Method by lazy { holderType.getDeclaredMethod("publishIfUpdated").apply { isAccessible = true } }

    override fun start(context: Context) {
        patcher.patch(
            holderType.getDeclaredMethod("updateMessages", Message::class.java),
            Hook { call ->
                try {
                    applyAndPublish(call.thisObject as StoreMessagesHolder, call.args[0] as Message)
                } catch (e: Throwable) {
                    logger.error("Could not show an edited message", e)
                }
            },
        )

        // The edit's own reply from the server (MessageQueue's success callback for edits).
        patcher.patch(
            Class.forName("com.discord.utilities.messagesend.MessageQueue\$doEdit\$2")
                .getDeclaredMethod("invoke", Message::class.java),
            Hook { call ->
                val edited = call.args[0] as Message? ?: return@Hook
                try {
                    StoreStream.getDispatcherYesThisIsIntentional().schedule {
                        try {
                            StoreStream.getMessages().handleMessageUpdate(edited)
                            StoreStream.getPinnedMessages().handleMessageUpdate(edited)
                        } catch (e: Throwable) {
                            logger.error("Could not apply an edit", e)
                        }
                    }
                } catch (e: Throwable) {
                    logger.error("Could not apply an edit", e)
                }
            },
        )
    }

    override fun stop(context: Context) {}

    /** After Discord's own update: merges the edit where Discord skipped it (detached channels), then publishes. */
    @Suppress("UNCHECKED_CAST")
    private fun applyAndPublish(holder: StoreMessagesHolder, edit: Message) {
        val channelId = edit.g()
        synchronized(holder) {
            val active = activeField.get(holder) as Set<Long>
            if (!active.contains(channelId)) return
            val detached = detachedField.get(holder) as Set<Long>
            if (detached.contains(channelId)) {
                val channel = (messagesField.get(holder) as Map<Long, TreeMap<Long, ChatMessage>>)[channelId] ?: return
                val cached = channel[edit.o()] ?: return
                channel[edit.o()] = cached.merge(edit)
                (updatedField.get(holder) as MutableSet<Long>).add(channelId)
            }
            publish.invoke(holder)
        }
    }
}
