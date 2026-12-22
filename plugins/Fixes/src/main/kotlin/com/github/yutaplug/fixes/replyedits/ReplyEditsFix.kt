package com.github.yutaplug.fixes.replyedits

import android.content.Context
import com.aliucord.patcher.PreHook
import com.discord.api.message.allowedmentions.MessageAllowedMentions
import com.discord.api.message.allowedmentions.MessageAllowedMentionsTypes
import com.discord.models.message.Message
import com.discord.stores.StoreMessageReplies
import com.discord.stores.StoreMessages
import com.discord.stores.StoreStream
import com.github.yutaplug.fixes.Fix

/**
 * Saving an edit works out a message's mentions again, and a reply pings unless the edit says it doesn't. Discord
 * 126.21 says so (MessageManager.getAllowedMentionsForMessageEdit), but only when it has the message replied to: when
 * that was deleted, or marked as not loaded (which a reply to your reply does once the first message is out of the
 * loaded chat), it leaves it out, and the edit turned the ping on.
 *
 * Whether the reply pings is told from the message itself here. Hooked on the store's method, which runs once per
 * saved edit, as Discord's own is private.
 */
internal class ReplyEditsFix :
    Fix(
        "ReplyEdits",
        "Editing replies",
        "Editing a reply that doesn't ping no longer turns its ping on when the message it replies to was deleted or " +
            "isn't loaded.",
    ) {
    override fun start(context: Context) {
        patcher.patch(
            StoreMessages::class.java.getDeclaredMethod(
                "editMessage",
                java.lang.Long.TYPE,
                java.lang.Long.TYPE,
                String::class.java,
                MessageAllowedMentions::class.java,
            ),
            PreHook { call ->
                if (call.args[3] != null) return@PreHook
                try {
                    val message = (call.thisObject as StoreMessages).getMessage(call.args[1] as Long, call.args[0] as Long)
                    if (message != null && staysSilent(message)) {
                        // The last number marks the users and roles lists as left out.
                        call.args[3] = MessageAllowedMentions(
                            MessageAllowedMentionsTypes.values().asList(),
                            null,
                            null,
                            false,
                            6,
                        )
                    }
                } catch (e: Throwable) {
                    logger.error("Couldn't check if an edited reply pings", e)
                }
            },
        )
    }

    override fun stop(context: Context) {}

    private fun staysSilent(message: Message): Boolean {
        if (message.type != REPLY) return false
        val repliedTo = message.messageReference?.c() ?: return false
        // With the message replied to loaded, Discord has already checked, and found that it pings.
        val state = StoreStream.getRepliedMessages().allMessageReferences[repliedTo]
        if (state is StoreMessageReplies.MessageState.Loaded) return false
        return !ReplyPing.isOn(message.content, message.mentions?.map { it.id })
    }

    private companion object {
        const val REPLY = 19
    }
}
