package com.github.yutaplug.fixes.missingmessages

import android.content.Context
import com.discord.gateway.GatewaySocket
import com.discord.stores.StoreGatewayConnection
import com.discord.stores.StoreMessagesLoader
import com.discord.stores.StoreStream
import com.discord.utilities.channel.ChannelSelector
import com.github.yutaplug.fixes.Fix

/**
 * A channel's messages are loaded once, and new ones are added as Discord's connection hears of them. When a new
 * session starts, what was sent since the last one is unknown, so Discord forgets which channels are loaded
 * (`StoreMessagesLoader.handleConnected(false)`) and loads them again when they're opened.
 *
 * It only does so when "connected" turns from true to false, and that turns true once a session is ready, which can
 * take over 5 seconds. Closing the app before then leaves it false, so the next session's false is dropped as nothing
 * new (`StoreGatewayConnection.getConnected` is `distinctUntilChanged`). The channels opened in those seconds still
 * count as loaded, and everything sent in them until the next session is missing, also when opened from its
 * notification, until a jump to one of the messages loads them.
 *
 * Here Discord is told itself, each time a connection opens while there's no session to go on with.
 *
 * [OldCopies] is for messages that are there, but as they were in an earlier session.
 */
internal class MissingMessagesFix :
    Fix(
        "MissingMessages",
        "Missing messages",
        "Messages sent while the app was in the background are no longer missing from a channel when you open it, like " +
            "from their notification. A message you open from a reaction's notification or a link also shows its " +
            "newest reactions and edits, instead of an old copy.",
    ) {
    private val oldCopies by lazy { OldCopies(logger) }

    private val connectedField by lazy { field(GatewaySocket::class.java, "connected") }
    private val stateField by lazy { field(GatewaySocket::class.java, "connectionState") }
    private val hadSessionField by lazy { field(StoreMessagesLoader::class.java, "hasConnected") }

    private var socket: GatewaySocket? = null

    /** Whether a connection was opened before, ready or not. The app's first one has nothing to make up for. */
    @Volatile private var openedBefore = false

    /** Told on the socket's own thread, once per connection, right before it continues or starts a session. */
    private val listener = object : GatewaySocket.DefaultListener() {
        override fun onConnected(gatewaySocket: GatewaySocket) {
            val first = !openedBefore
            openedBefore = true
            try {
                // While it's true, Discord either continues the session or notices the change by itself.
                if (!first && !connectedField.getBoolean(gatewaySocket)) loadAgain()
            } catch (e: Throwable) {
                logger.error("Couldn't check if messages were missed", e)
            }
        }
    }

    /** At startup, Discord makes the socket on the stores' thread, in work queued before plugins start. */
    override fun start(context: Context) {
        oldCopies.start(patcher)
        onStoreThread { listen() }
    }

    private fun listen() {
        val current = field(StoreGatewayConnection::class.java, "socket").get(StoreStream.getGatewaySocket()) as GatewaySocket
        socket = current
        current.listeners.add(listener)
        if (stateField.getInt(current) >= IDENTIFYING) openedBefore = true
    }

    override fun stop(context: Context) {
        oldCopies.stop()
        onStoreThread {
            socket?.listeners?.remove(listener)
            socket = null
            openedBefore = false
        }
    }

    /** What Discord does when it notices: the open channel is loaded again now, the others once they're opened. */
    private fun loadAgain() = onStoreThread {
        val loader = StoreStream.getMessagesLoader()
        // It skips this until a session was ready once.
        hadSessionField.setBoolean(loader, true)
        StoreStream.getMessages().handleConnected(false)
        loader.handleConnected(false)
        logger.info("The last connection closed before it was ready: loading messages again")
    }

    private fun onStoreThread(work: () -> Unit) {
        ChannelSelector.getInstance().dispatcher.schedule {
            try {
                work()
            } catch (e: Throwable) {
                logger.error("Couldn't look for missed messages", e)
            }
        }
    }

    private fun field(type: Class<*>, name: String) = type.getDeclaredField(name).apply { isAccessible = true }

    private companion object {
        /** `GatewaySocket.connectionState`: 0 closed, 1 waiting, 2 connecting, 3 identifying, 4 resuming, 5 ready. */
        const val IDENTIFYING = 3
    }
}
