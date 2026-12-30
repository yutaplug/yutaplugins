package com.github.yutaplug.bettermessagelogger

import com.discord.stores.StoreMessagesLoader
import com.discord.stores.StoreMessagesLoader.ChannelLoadedState
import com.discord.stores.StoreStream

/**
 * How much of a channel Discord has loaded. Its own observable for this comes too late, on another thread, while the
 * loader's map is always up to date before the messages it goes with are shown.
 */
internal class LoadedHistory(private val reportError: (String, Throwable) -> Unit) {
    private val states = try {
        StoreMessagesLoader::class.java.getDeclaredField("channelLoadedStates").apply { isAccessible = true }
    } catch (error: Exception) {
        reportError("find which messages are loaded", error)
        null
    }

    /** Null when nothing of the channel was loaded yet. */
    fun of(channelId: Long): ChannelLoadedState? {
        val field = states ?: return null
        return try {
            val loader = StoreStream.getMessagesLoader()
            // Discord changes the map under this lock.
            synchronized(loader) { (field.get(loader) as Map<*, *>)[channelId] as? ChannelLoadedState }
        } catch (error: Exception) {
            reportError("read which messages are loaded", error)
            null
        }
    }
}
