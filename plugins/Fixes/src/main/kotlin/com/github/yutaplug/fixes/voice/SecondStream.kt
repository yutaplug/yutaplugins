package com.github.yutaplug.fixes.voice

import com.aliucord.Logger
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.aliucord.utils.RxUtils.subscribe
import com.discord.app.AppLog
import com.discord.models.domain.ModelApplicationStream
import com.discord.models.domain.StreamCreateOrUpdate
import com.discord.models.domain.StreamDelete
import com.discord.models.domain.StreamServerUpdate
import com.discord.rtcconnection.RtcConnection
import com.discord.stores.StoreApplicationStreaming
import com.discord.stores.StoreApplicationStreaming.ActiveApplicationStream
import com.discord.stores.StoreStream
import com.discord.stores.StoreStreamRtcConnection
import com.discord.stores.updates.ObservationDeckProvider
import com.discord.utilities.debug.DebugPrintableCollection
import com.discord.utilities.networking.NetworkMonitor
import com.discord.utilities.time.ClockFactory
import com.github.yutaplug.fixes.FixPatcher
import rx.Subscription
import java.lang.reflect.Method

/**
 * Part of [WatchWhileSharing]: someone else's stream, watched while you share your own screen.
 *
 * Discord 126.21 knows one stream at a time ("the active one"), and its connection. While that's your own, watching
 * another would end it. So while you share, a stream you pick gets a connection store of its own here, and the
 * gateway's events about it go there. Once you stop sharing, it's handed back to Discord. Everything but [shown] is
 * only touched on Discord's store thread, where its stores work too. [changed] is called there after [shown] changed.
 */
internal class SecondStream(
    private val patcher: FixPatcher,
    private val logger: Logger,
    private val changed: () -> Unit,
) {
    /** The stream and how it's doing, or null when there's none. */
    @Volatile var shown: ActiveApplicationStream? = null
        private set

    private var connection: StoreStreamRtcConnection? = null

    /** Follows your own share, while there's a second stream. */
    private var sharing: Subscription? = null

    /** What you watched when you started to share. */
    private var watchedBefore: String? = null

    /** Streams left just now: the gateway confirms that with an event, which mustn't end them if watched again. */
    private val left = HashSet<String>()

    private val dispatcher get() = StoreStream.getDispatcherYesThisIsIntentional()
    private val streams get() = StoreStream.getApplicationStreaming()
    private val main get() = StoreStream.getStreamRtcConnection()
    private val key get() = shown?.stream?.encodedStreamKey

    /** How well the stream's connection does, for the badge on its tile. */
    val quality: RtcConnection.Quality? get() = connection?.state?.connectionQuality

    fun start() {
        val target = Class.forName("com.discord.stores.StoreApplicationStreaming\$targetStream\$1")
        val targetKey = target.getDeclaredField("\$streamKey").apply { isAccessible = true }
        val targetForce = target.getDeclaredField("\$force").apply { isAccessible = true }
        patcher.patch(
            called(target),
            PreHook { call ->
                val wanted = targetKey.get(call.thisObject) as String
                val force = targetForce.getBoolean(call.thisObject)
                val mine = myShare() ?: return@PreHook
                val stream = KEYS.decodeStreamKey(wanted)
                if (stream.ownerId == mine.stream.ownerId) {
                    // The gateway started over, and doesn't know what was watched.
                    if (force) key?.let { watch(it, startOver = true) }
                } else if (stream.channelId == mine.stream.channelId) {
                    call.result = null
                    watch(wanted, force)
                }
            },
        )

        val create = called(Class.forName("com.discord.stores.StoreApplicationStreaming\$createStream\$1"))
        patcher.patch(
            create,
            PreHook {
                val active = active()
                watchedBefore = active?.takeIf { it.state.isStreamActive && it.stream.ownerId != myId() }?.stream?.encodedStreamKey
            },
        )
        patcher.patch(
            create,
            Hook {
                val before = watchedBefore ?: return@Hook
                watchedBefore = null
                if (myShare() == null) return@Hook
                left.add(before)
                watch(before)
            },
        )

        event(CREATED) { event ->
            event as StreamCreateOrUpdate
            if (event.streamKey != key) return@event false
            val open = connection ?: connect().also { connection = it }
            open.handleStreamCreate(event)
            update(event)
            true
        }
        event(UPDATED) { event ->
            event as StreamCreateOrUpdate
            if (event.streamKey != key) return@event false
            update(event)
            true
        }
        event(DELETED) { event ->
            ended(event as StreamDelete)
        }
        event(SERVER) { event ->
            event as StreamServerUpdate
            if (event.streamKey != key) return@event false
            connection?.handleStreamServerUpdate(event)
            true
        }

        patchConnection()
    }

    fun stop() {
        dispatcher.schedule {
            drop(true)
            left.clear()
        }
    }

    /** Stops watching it. Your own share goes on. */
    fun leave() {
        dispatcher.schedule { drop(true) }
    }

    private fun watch(wanted: String, startOver: Boolean = false) {
        if (!startOver && wanted == key && shown?.state?.isStreamActive == true) return
        drop(!startOver)
        val stream = KEYS.decodeStreamKey(wanted)
        shown = ActiveApplicationStream(ActiveApplicationStream.State.CONNECTING, stream)
        StoreStream.getGatewaySocket().streamWatch(wanted)
        sharing = streams.observeActiveStream().subscribe { dispatcher.schedule { afterSharing() } }
        changed()
    }

    private fun update(event: StreamCreateOrUpdate) {
        setState(if (event.paused) ActiveApplicationStream.State.PAUSED else ActiveApplicationStream.State.ACTIVE)
        setViewers(event.streamKey, event.viewerIds)
    }

    /** A stream ended or was left. Returns whether Discord's own stores mustn't hear of it. */
    private fun ended(event: StreamDelete): Boolean {
        val ended = event.streamKey
        val asked = event.reason == StreamDelete.Reason.USER_REQUESTED
        if (left.remove(ended) && asked) return true
        if (ended != key) {
            // Discord ends the stream it's connected to whichever one the event is about, so that would be yours.
            val mine = myShare() ?: return false
            if (ended == mine.stream.encodedStreamKey) return false
            setViewers(ended, null)
            return true
        }
        when {
            event.unavailable -> disconnect(ActiveApplicationStream.State.RECONNECTING)
            asked -> drop(false)
            event.reason == StreamDelete.Reason.STREAM_FULL -> disconnect(ActiveApplicationStream.State.DENIED_FULL)
            else -> disconnect(ActiveApplicationStream.State.ENDED)
        }
        return true
    }

    /** Once you don't share anymore, Discord can watch the stream itself. */
    private fun afterSharing() {
        val watched = shown ?: return
        if (myShare() != null) return
        val watching = watched.state.isStreamActive
        drop(true)
        val here = StoreStream.getVoiceChannelSelected().selectedVoiceChannelId == watched.stream.channelId
        val free = active()?.state?.isStreamActive != true
        if (watching && here && free) streams.targetStream(watched.stream.encodedStreamKey, false)
    }

    private fun setState(state: ActiveApplicationStream.State) {
        val stream = shown?.stream ?: return
        shown = ActiveApplicationStream(state, stream)
        changed()
    }

    private fun disconnect(state: ActiveApplicationStream.State) {
        closeConnection()
        setState(state)
    }

    private fun drop(tell: Boolean) {
        val old = shown ?: return
        val oldKey = old.stream.encodedStreamKey
        sharing?.unsubscribe()
        sharing = null
        closeConnection()
        shown = null
        setViewers(oldKey, null)
        if (tell && old.state.isStreamActive) {
            left.add(oldKey)
            StoreStream.getGatewaySocket().streamDelete(oldKey)
        }
        changed()
    }

    private fun closeConnection() {
        val owner = shown?.stream?.ownerId ?: return
        connection?.handleStreamDelete()
        connection = null
        StoreStreamRtcConnection.`access$getStoreStream$p`(main).handleApplicationStreamUpdate(owner, null)
    }

    /** Who watches a stream, which the voice channel's list shows. */
    private fun setViewers(stream: String, viewers: List<Long>?) {
        @Suppress("UNCHECKED_CAST")
        val all = VIEWERS.get(streams) as HashMap<String, List<Long>>
        if (viewers == null) all.remove(stream) else all[stream] = viewers
        streams.markChanged()
    }

    private fun active(): ActiveApplicationStream? =
        StoreApplicationStreaming.`access$getActiveApplicationStream$p`(streams)

    private fun myId() = StoreStream.getUsers().me.id

    private fun myShare() = active()?.takeIf { it.state.isStreamActive && it.stream.ownerId == myId() }

    // region connection

    /** A second one of Discord's own stores for a stream's connection, with what the first one was given. */
    private fun connect(): StoreStreamRtcConnection {
        val first = main
        val second = StoreStreamRtcConnection(
            StoreStream.getMediaEngine(),
            StoreStream.getUsers(),
            StoreStreamRtcConnection.`access$getStoreStream$p`(first),
            dispatcher,
            ClockFactory.get(),
            StoreStream.getAnalytics(),
            StoreStream.getRtcConnection(),
            ObservationDeckProvider.get(),
            AppLog.g,
            DEBUG.get(first) as DebugPrintableCollection,
        )
        second.init(NETWORK.get(first) as NetworkMonitor)
        SESSION.set(second, SESSION.get(first))
        StoreStreamRtcConnection.`access$setStreamVolume$p`(second, first.streamVolume)
        return second
    }

    private fun patchConnection() {
        // Discord's stores take every stream connection's state for the first one's.
        patcher.patch(
            StoreStreamRtcConnection.RtcConnectionListener::class.java
                .getDeclaredMethod("onStateChange", RtcConnection.StateChange::class.java),
            PreHook { call ->
                val store = (call.thisObject as StoreStreamRtcConnection.RtcConnectionListener).`this$0`
                if (store === main) return@PreHook
                val change = call.args[0] as RtcConnection.StateChange
                call.result = null
                dispatcher.schedule {
                    if (store === connection) {
                        // Asks for a new server when this one is gone.
                        StoreStream.getGatewaySocket().handleRtcConnectionStateChanged(change)
                        store.handleStreamRtcConnectionStateChange(change.a)
                    }
                }
            },
        )
        // The volume slider and which stream is in front: Discord only tells the first one.
        patcher.patch(
            StoreStreamRtcConnection::class.java
                .getDeclaredMethod("updateStreamVolume", Float::class.javaPrimitiveType),
            Hook { call ->
                if (call.thisObject === main) connection?.updateStreamVolume(call.args[0] as Float)
            },
        )
        patcher.patch(
            StoreStreamRtcConnection::class.java
                .getDeclaredMethod("updateFocusedParticipant", Long::class.javaObjectType),
            PreHook { call ->
                val second = connection ?: return@PreHook
                if (call.thisObject !== main) return@PreHook
                second.updateFocusedParticipant(call.args[0] as Long?)
                call.args[0] = null
            },
        )
    }

    // endregion

    /** [handle] gets a gateway event before Discord's stores do, which only get it when that returns false. */
    private fun event(number: Int, handle: (Any) -> Boolean) {
        val listener = Class.forName("com.discord.stores.StoreStream\$initGatewaySocketListeners\$$number")
        patcher.patch(
            called(listener),
            PreHook { call ->
                try {
                    if (handle(call.args[0])) call.result = null
                } catch (e: Throwable) {
                    logger.error("Couldn't follow a stream", e)
                }
            },
        )
    }

    /** A Discord lambda's `invoke` that its caller calls, not the typed one of the same name behind it. */
    private fun called(lambda: Class<*>): Method =
        lambda.declaredMethods.first { it.name == "invoke" && it.returnType == Any::class.java }

    private companion object {
        // Which of Discord's gateway listeners (StoreStream.initGatewaySocketListeners) is for what.
        const val CREATED = 58
        const val UPDATED = 59
        const val DELETED = 60
        const val SERVER = 61

        /** The Java field: Kotlin takes `ModelApplicationStream.Companion` for the class of that name. */
        val KEYS = ModelApplicationStream::class.java.getDeclaredField("Companion").get(null) as ModelApplicationStream.Companion

        val VIEWERS = StoreApplicationStreaming::class.java.getDeclaredField("streamSpectators").apply { isAccessible = true }
        val DEBUG = field("dpc")
        val NETWORK = field("networkMonitor")
        val SESSION = field("sessionId")

        private fun field(name: String) =
            StoreStreamRtcConnection::class.java.getDeclaredField(name).apply { isAccessible = true }
    }
}
