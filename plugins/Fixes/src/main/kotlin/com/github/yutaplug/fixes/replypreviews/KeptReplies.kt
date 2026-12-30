package com.github.yutaplug.fixes.replypreviews

import com.aliucord.Logger
import com.aliucord.patcher.PreHook
import com.discord.models.message.Message
import com.discord.stores.StoreMessageReplies
import com.discord.stores.StoreMessages
import com.discord.stores.StoreMessagesHolder
import com.discord.stores.StoreStream
import com.github.yutaplug.fixes.FixPatcher

/**
 * The line above a reply comes from a list of the messages replied to, which Discord fills with every reply it hears of,
 * in any channel. It keeps the last 1000 and drops the oldest, also one that a reply in a loaded chat needs: that reply
 * then says "Message could not be loaded.", even with the message on screen, until its channel is loaded again. The
 * longer the app stays connected, the sooner that happens.
 *
 * Here what the loaded chats' replies need is kept, and only the rest is dropped, a few hundred at a time. Discord also
 * never forgot which channel a dropped one was in, and goes through all of those at each new reply: they're removed too.
 *
 * The hooked method runs once per message added to the list, on the stores' thread. Java's own map calls it, so it isn't
 * inlined like Discord's small methods can be.
 */
internal class KeptReplies(private val logger: Logger) {
    private val messagesField = field(StoreMessagesHolder::class.java, "messages")
    private val holderField = field(StoreMessages::class.java, "holder")
    private val channelsField = field(StoreMessageReplies::class.java, "channelMap")

    /** How many the list may have before it's looked through again. Stores' thread only, like [broken]. */
    private var limit = MOST

    /** Set when something went wrong, which leaves the list to Discord. */
    private var broken = false

    fun start(patcher: FixPatcher) {
        limit = MOST
        broken = false
        patcher.patch(
            Class.forName("com.discord.stores.StoreMessageReplies\$MessageCache")
                .getDeclaredMethod("removeEldestEntry", Map.Entry::class.java),
            PreHook { call ->
                if (broken) return@PreHook
                try {
                    @Suppress("UNCHECKED_CAST")
                    val replied = call.thisObject as MutableMap<Long, Any>
                    if (replied.size > limit) dropUnneeded(replied)
                    call.result = false
                } catch (e: Throwable) {
                    broken = true
                    logger.error("Couldn't keep the messages replied to", e)
                }
            },
        )
    }

    private fun dropUnneeded(replied: MutableMap<Long, Any>) {
        val needed = neededIds()
        dropOldest(replied, needed, MOST - ROOM)
        limit = Math.max(MOST, replied.size + ROOM)
        @Suppress("UNCHECKED_CAST")
        val channels = channelsField.get(StoreStream.getRepliedMessages()) as MutableMap<Long, Set<Long>>
        forgetDropped(channels, replied.keys, needed)
    }

    /**
     * The messages that replies in the loaded chats are to, and threads' first messages. Discord takes the same lock on
     * this thread right before, to look a message up.
     */
    private fun neededIds(): Set<Long> {
        val needed = HashSet<Long>()
        val holder = holderField.get(StoreStream.getMessages()) as StoreMessagesHolder
        synchronized(holder) {
            @Suppress("UNCHECKED_CAST")
            for (chat in (messagesField.get(holder) as Map<Long, Map<Long, Message>>).values) {
                for (message in chat.values) {
                    if (message.isEmbeddedMessageType) message.messageReference?.c()?.let { needed.add(it) }
                }
            }
        }
        return needed
    }

    private fun field(type: Class<*>, name: String) = type.getDeclaredField(name).apply { isAccessible = true }

    companion object {
        /** As many as Discord keeps. */
        private const val MOST = 1000

        /** How many can be added before the list is looked through again. */
        private const val ROOM = 250

        /** Drops the oldest of [replied] that aren't [needed] until [target] are left, or only needed ones. */
        fun dropOldest(replied: MutableMap<Long, *>, needed: Set<Long>, target: Int) {
            var extra = replied.size - target
            val ids = replied.keys.iterator()
            while (extra > 0 && ids.hasNext()) {
                if (needed.contains(ids.next())) continue
                ids.remove()
                extra--
            }
        }

        /** Takes what's no longer in the list out of [channels]. One that's [needed] stays, or its reply loses its line. */
        fun forgetDropped(channels: MutableMap<Long, Set<Long>>, kept: Set<Long>, needed: Set<Long>) {
            val entries = channels.entries.iterator()
            while (entries.hasNext()) {
                val entry = entries.next()
                val left = LinkedHashSet<Long>()
                for (id in entry.value) if (kept.contains(id) || needed.contains(id)) left.add(id)
                if (left.isEmpty()) {
                    entries.remove()
                } else if (left.size < entry.value.size) {
                    entry.setValue(left)
                }
            }
        }
    }
}
