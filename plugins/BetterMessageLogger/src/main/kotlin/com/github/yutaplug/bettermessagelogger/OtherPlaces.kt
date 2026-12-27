package com.github.yutaplug.bettermessagelogger

import java.util.concurrent.ConcurrentHashMap

/** A channel, thread or DM of an account that isn't the open one. [guildId] is null for DMs. */
internal class OtherChannel(val id: Long, val name: String?, val type: Int, val guildId: Long?, val parentId: Long?) {
    val isThread get() = type == NEWS_THREAD || type == PUBLIC_THREAD || type == PRIVATE_THREAD

    /** "#general", or a DM's name as it is. */
    val label get() = name?.let { if (guildId == null || isThread) it else "#$it" }

    private companion object {
        const val NEWS_THREAD = 10
        const val PUBLIC_THREAD = 11
        const val PRIVATE_THREAD = 12
    }
}

/**
 * The servers and channels of the other accounts being logged. Discord's own stores only have the open account's, and
 * the filters and the dashboard need to know where a message was. Empty while no other account is on.
 *
 * Channels of big servers aren't kept: Discord sends no messages of those to a connection that never opened them.
 */
internal object OtherPlaces {
    private val servers = ConcurrentHashMap<Long, String>()
    private val channels = ConcurrentHashMap<Long, OtherChannel>()

    fun addServer(id: Long, name: String) {
        servers[id] = name
    }

    fun addChannel(channel: OtherChannel) {
        channels[channel.id] = channel
    }

    fun server(id: Long): String? = servers[id]

    fun channel(id: Long): OtherChannel? = channels[id]

    fun clear() {
        servers.clear()
        channels.clear()
    }
}
