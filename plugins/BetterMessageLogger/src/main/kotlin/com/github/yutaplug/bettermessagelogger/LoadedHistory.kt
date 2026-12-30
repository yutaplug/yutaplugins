package com.github.yutaplug.bettermessagelogger

import com.discord.stores.StoreMessagesLoader
import com.discord.stores.StoreMessagesLoader.ChannelLoadedState
import com.discord.stores.StoreStream
import rx.Observable
import rx.Subscription
import rx.functions.Action1

/**
 * How much of each channel Discord has loaded, before the messages it goes with are shown.
 *
 * Discord's own observable for this comes too late, on another thread, so this listens to the subject behind it, which
 * tells right away. Never read the loader's map under its lock instead: the chat's list is often made while Discord
 * holds the lock of its `ObservationDeck`, and a jump to a message takes that one while it holds the loader's. The two
 * then waited for each other, and the app froze for good (1.1.7).
 */
internal class LoadedHistory(private val reportError: (String, Throwable) -> Unit) {
    // Each one Discord sends is a copy of its own, which nothing changes afterwards.
    @Volatile private var states: Map<Long, ChannelLoadedState> = emptyMap()
    private var watch: Subscription? = null

    fun start() {
        stop()
        try {
            val subject = StoreMessagesLoader::class.java.getDeclaredField("channelLoadedStateSubject").apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST")
            val changes = subject.get(StoreStream.getMessagesLoader()) as Observable<Map<Long, ChannelLoadedState>>
            watch = changes.W(
                Action1 { states = it },
                Action1<Throwable> { reportError("follow which messages are loaded", it) },
            )
        } catch (error: Exception) {
            reportError("find which messages are loaded", error)
        }
    }

    fun stop() {
        watch?.unsubscribe()
        watch = null
        states = emptyMap()
    }

    /** Null when nothing of the channel was loaded yet. */
    fun of(channelId: Long): ChannelLoadedState? = states[channelId]
}
