package com.github.yutaplug.bettermessagelogger

import android.os.SystemClock
import com.discord.models.deserialization.gson.InboundGatewayGsonParser
import com.discord.models.domain.Model.JsonReader
import f0.x
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.zip.Inflater
import com.discord.api.message.Message as ApiMessage

/**
 * A second, listen-only connection to Discord (docs.discord.food: Gateway) for an account that isn't the open one.
 *
 * Discord's own `GatewaySocket` can't be used for it: Aliucord and other plugins hook that class and take whatever
 * arrives there for the open account's, so an account switcher would even save the wrong login.
 *
 * Events are read as they're unpacked, never as one text: the first one alone can be many megabytes.
 */
internal class AccountConnection(
    private val login: SavedLogin,
    private val client: () -> x,
    private val timer: ScheduledExecutorService,
    private val identity: () -> Map<*, *>?,
    private val listener: Listener,
) {
    interface Listener {
        fun onCreated(accountId: Long, message: ApiMessage)

        fun onUpdated(accountId: Long, message: ApiMessage)

        fun onDeleted(channelId: Long, ids: List<Long>)

        fun onState(accountId: Long, state: State)

        /** [problem] never has anything Discord sent in it. */
        fun onProblem(problem: String)
    }

    enum class State {
        PAUSED,
        CONNECTING,
        CONNECTED,

        /** The saved login doesn't work anymore. */
        LOGGED_OUT,

        /** Discord doesn't accept the connection, and trying again won't change that. */
        REFUSED,
    }

    private var wanted = false
    private var over = false
    private var link: Link? = null
    private var retry: ScheduledFuture<*>? = null
    private var failures = 0

    // What a dropped connection is picked up again with, so Discord sends what was missed.
    private var session: String? = null
    private var sessionAddress: String? = null
    private var sequence: Int? = null

    @Volatile var state = State.PAUSED
        private set

    /** Connects, or picks the last connection up again. Not on the main thread. */
    @Synchronized
    fun open() {
        if (over) return
        wanted = true
        if (link == null && retry == null) connect()
    }

    /** Disconnects, but keeps what's needed to pick the connection up again. */
    @Synchronized
    fun pause() {
        if (over) return
        wanted = false
        drop(KEEP_SESSION)
        show(State.PAUSED)
    }

    /** Disconnects for good. */
    @Synchronized
    fun end() {
        wanted = false
        over = true
        drop(NORMAL)
        session = null
    }

    private fun connect() {
        show(State.CONNECTING)
        val address = sessionAddress?.takeIf { session != null } ?: ADDRESS
        val opened = Link()
        link = opened
        try {
            opened.socket = client().g(Request.a().f(address + OPTIONS).a(), opened)
        } catch (error: Exception) {
            lost(opened, "Couldn't start connecting (${error.javaClass.simpleName})")
        }
    }

    private fun drop(code: Int) {
        retry?.cancel(false)
        retry = null
        val old = link ?: return
        link = null
        old.close(code)
    }

    /** [from] stopped working: tries again after a while, longer each time. */
    @Synchronized
    private fun lost(from: Link, problem: String?) {
        if (link !== from) return
        if (problem != null) listener.onProblem(problem)
        // Only a connection that lasted counts as working, so one that keeps failing right away is tried less and less.
        if (from.readyAt != 0L && SystemClock.elapsedRealtime() - from.readyAt > LASTED_MS) failures = 0
        drop(KEEP_SESSION)
        if (!wanted) return
        show(State.CONNECTING)
        val wait = Math.min(LONGEST_WAIT_MS, FIRST_WAIT_MS shl Math.min(failures, MOST_DOUBLINGS))
        failures++
        retry = timer.schedule({ tryAgain() }, wait + (Math.random() * FIRST_WAIT_MS).toLong(), TimeUnit.MILLISECONDS)
    }

    @Synchronized
    private fun tryAgain() {
        retry = null
        if (wanted && !over && link == null) connect()
    }

    @Synchronized
    private fun giveUp(from: Link, why: State) {
        if (link !== from) return
        end()
        show(why)
    }

    private fun show(now: State) {
        if (state == now) return
        state = now
        listener.onState(login.id, now)
    }

    @Synchronized
    private fun forgetSession(from: Link) {
        if (link === from) session = null
    }

    /** One socket. Whatever comes from it after it was replaced or closed is ignored. */
    private inner class Link : WebSocketListener() {
        var socket: WebSocket? = null
        var readyAt = 0L
            private set

        private val unpacker = Unpacker()
        private var heart: ScheduledFuture<*>? = null

        @Volatile private var unanswered = false
        private var toldAboutEvent = false

        private val current get() = synchronized(this@AccountConnection) { link === this }

        fun close(code: Int) {
            heart?.cancel(false)
            heart = null
            try {
                socket?.e(code, null)
            } catch (_: Exception) {
                // Closed already.
            }
        }

        private fun send(webSocket: WebSocket, op: Int, data: Any?) {
            webSocket.a(JSONObject().put("op", op).put("d", data ?: JSONObject.NULL).toString())
        }

        // region Socket

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            if (!current) return
            try {
                if (!unpacker.add(bytes.l())) return
            } catch (error: Exception) {
                return lost(this, "Couldn't unpack an event (${error.javaClass.simpleName})")
            }
            try {
                read(webSocket, JsonReader(InputStreamReader(unpacker, Charsets.UTF_8)))
            } catch (error: Exception) {
                // One event that can't be read shouldn't cost the connection.
                if (!toldAboutEvent) listener.onProblem("Couldn't read an event (${error.javaClass.simpleName})")
                toldAboutEvent = true
            }
            try {
                // Each event is unpacked with the ones before it, so also the parts nobody read have to go through.
                unpacker.drain()
            } catch (error: Exception) {
                lost(this, "Couldn't unpack an event (${error.javaClass.simpleName})")
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            when (code) {
                LOGGED_OUT -> giveUp(this, State.LOGGED_OUT)
                in REFUSALS -> {
                    listener.onProblem("Discord refused the connection ($code)")
                    giveUp(this, State.REFUSED)
                }
                else -> {
                    if (code in SESSION_ENDS) forgetSession(this)
                    lost(this, null)
                }
            }
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            unpacker.end()
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            unpacker.end()
            lost(this, null)
        }

        // endregion

        private fun read(webSocket: WebSocket, json: JsonReader) {
            var op = -1
            var event: String? = null
            // Discord sends what an event is before its data, which its own app relies on too.
            json.eachField { name ->
                when (name) {
                    "t" -> event = json.nextStringOrNull()
                    "s" -> json.nextIntOrNull()?.let(::advance)
                    "op" -> op = json.nextInt(-1)
                    "d" -> when (op) {
                        OP_EVENT -> readEvent(event, json)
                        OP_HELLO -> hello(webSocket, json)
                        OP_INVALID_SESSION -> {
                            if (!json.nextBoolean(false)) forgetSession(this)
                            lost(this, null)
                        }
                        else -> json.skipValue()
                    }
                    else -> json.skipValue()
                }
            }
            when (op) {
                OP_HEARTBEAT -> beat(webSocket)
                OP_HEARTBEAT_ANSWER -> unanswered = false
                OP_RECONNECT -> lost(this, null)
            }
        }

        private fun advance(to: Int) = synchronized(this@AccountConnection) { if (link === this) sequence = to }

        private fun hello(webSocket: WebSocket, json: JsonReader) {
            var interval = 0L
            json.eachField { if (it == "heartbeat_interval") interval = json.nextLong(0) else json.skipValue() }
            if (interval <= 0) throw IOException("No heartbeat interval")
            synchronized(this@AccountConnection) {
                if (link !== this) return
                heart = timer.scheduleAtFixedRate(
                    { if (unanswered) lost(this, null) else beat(webSocket, expectAnswer = true) },
                    (Math.random() * interval).toLong(),
                    interval,
                    TimeUnit.MILLISECONDS,
                )
                val known = session
                if (known != null) {
                    val resume = JSONObject().put("token", login.token).put("session_id", known).put("seq", sequence ?: 0)
                    return send(webSocket, OP_RESUME, resume)
                }
                sequence = null
            }
            val properties = identity()
            if (properties == null) {
                listener.onProblem("Couldn't read how Discord's own connection identifies itself")
                return giveUp(this, State.REFUSED)
            }
            send(
                webSocket,
                OP_IDENTIFY,
                JSONObject()
                    .put("token", login.token)
                    .put("capabilities", CAPABILITIES)
                    .put("properties", JSONObject(properties))
                    .put("compress", false)
                    .put("large_threshold", BIG_SERVER)
                    // Asks not to be shown as online, and not to hold back notifications on the account's other devices.
                    .put(
                        "presence",
                        JSONObject().put("status", "invisible").put("since", 0).put("activities", JSONArray()).put("afk", true),
                    ),
            )
        }

        private fun beat(webSocket: WebSocket, expectAnswer: Boolean = false) {
            if (!current) return
            if (expectAnswer) unanswered = true
            send(webSocket, OP_HEARTBEAT, synchronized(this@AccountConnection) { sequence })
        }

        // region Events

        private fun readEvent(event: String?, json: JsonReader) {
            when (event) {
                "READY" -> readReady(json)
                "RESUMED" -> {
                    json.skipValue()
                    ready()
                }
                "MESSAGE_CREATE" -> readMessage(json)?.let { listener.onCreated(login.id, it) }
                "MESSAGE_UPDATE" -> readMessage(json)?.let { listener.onUpdated(login.id, it) }
                "MESSAGE_DELETE", "MESSAGE_DELETE_BULK" -> readDeletion(json)
                "CHANNEL_CREATE", "CHANNEL_UPDATE", "THREAD_CREATE", "THREAD_UPDATE" ->
                    readChannel(json, null)?.let { OtherPlaces.addChannel(it.named(emptyMap())) }
                "GUILD_CREATE" -> readServer(json)
                else -> json.skipValue()
            }
        }

        private fun ready() {
            synchronized(this@AccountConnection) {
                if (link !== this) return
                readyAt = SystemClock.elapsedRealtime()
                show(State.CONNECTED)
            }
        }

        private fun readMessage(json: JsonReader): ApiMessage? = InboundGatewayGsonParser.fromJson(json, ApiMessage::class.java)

        private fun readDeletion(json: JsonReader) {
            var channelId = 0L
            val ids = ArrayList<Long>()
            json.eachField {
                when (it) {
                    "id" -> ids.add(json.nextLong(0))
                    "ids" -> ids.addAll(json.readIds())
                    "channel_id" -> channelId = json.nextLong(0)
                    else -> json.skipValue()
                }
            }
            if (channelId != 0L && ids.isNotEmpty()) listener.onDeleted(channelId, ids)
        }

        private fun readReady(json: JsonReader) {
            var id = 0L
            var newSession: String? = null
            var address: String? = null
            val people = HashMap<Long, String>()
            var chats: List<ReadChannel> = emptyList()
            json.eachField { field ->
                when (field) {
                    "user" -> json.eachField { if (it == "id") id = json.nextLong(0) else json.skipValue() }
                    "session_id" -> newSession = json.nextStringOrNull()
                    "resume_gateway_url" -> address = json.nextStringOrNull()
                    "users" -> json.nextList<Any> {
                        readPerson(json, people)
                        null
                    }
                    "private_channels" -> chats = json.nextList<ReadChannel> { readChannel(json, null) }
                    "guilds" -> json.nextList<Any> {
                        readServer(json)
                        null
                    }
                    else -> json.skipValue()
                }
            }
            if (id != login.id) {
                listener.onProblem("The saved login is for a different account")
                return giveUp(this, State.LOGGED_OUT)
            }
            chats.forEach { OtherPlaces.addChannel(it.named(people)) }
            synchronized(this@AccountConnection) {
                if (link !== this) return
                session = newSession
                sessionAddress = address?.takeIf { it.startsWith("wss://") }
            }
            ready()
        }

        private fun readPerson(json: JsonReader, into: MutableMap<Long, String>): Long {
            var id = 0L
            var username: String? = null
            var name: String? = null
            json.eachField {
                when (it) {
                    "id" -> id = json.nextLong(0)
                    "username" -> username = json.nextStringOrNull()
                    "global_name" -> name = json.nextStringOrNull()
                    else -> json.skipValue()
                }
            }
            (name ?: username)?.let { into[id] = it }
            return id
        }

        private fun readChannel(json: JsonReader, server: Long?): ReadChannel? {
            var id = 0L
            var name: String? = null
            var type = 0
            var guildId = server
            var parentId: Long? = null
            var recipients: List<Long> = emptyList()
            val people = HashMap<Long, String>()
            json.eachField { field ->
                when (field) {
                    "id" -> id = json.nextLong(0)
                    "name" -> name = json.nextStringOrNull()
                    "type" -> type = json.nextInt(0)
                    "guild_id" -> guildId = json.nextLongOrNull() ?: server
                    "parent_id" -> parentId = json.nextLongOrNull()
                    "recipient_ids" -> recipients = json.readIds()
                    "recipients" -> recipients = json.nextList { readPerson(json, people) }
                    else -> json.skipValue()
                }
            }
            return if (id == 0L) null else ReadChannel(id, name, type, guildId, parentId, recipients, people)
        }

        private fun readServer(json: JsonReader) {
            var id = 0L
            var name: String? = null
            var big = false
            val found = ArrayList<ReadChannel>()
            json.eachField { field ->
                when (field) {
                    "id" -> id = json.nextLong(0)
                    "name" -> name = json.nextStringOrNull()
                    "large" -> big = json.nextBoolean(false)
                    "channels", "threads" -> json.nextList<Any> {
                        readChannel(json, null)?.let(found::add)
                        null
                    }
                    else -> json.skipValue()
                }
            }
            if (id == 0L) return
            name?.let { OtherPlaces.addServer(id, it) }
            if (!big) found.forEach { OtherPlaces.addChannel(it.named(emptyMap(), id)) }
        }

        // endregion
    }

    /** A channel as it was sent. A DM's name is only known once the people in it are. */
    private class ReadChannel(
        val id: Long,
        val name: String?,
        val type: Int,
        val guildId: Long?,
        val parentId: Long?,
        val recipients: List<Long>,
        val people: Map<Long, String>,
    ) {
        fun named(known: Map<Long, String>, server: Long? = guildId): OtherChannel {
            val title = name?.takeIf { it.isNotEmpty() }
                ?: recipients.mapNotNull { people[it] ?: known[it] }.takeIf { it.isNotEmpty() }?.joinToString(", ")
            return OtherChannel(id, title, type, server, parentId)
        }
    }

    /** Discord's compressed stream: one zlib stream that goes on from event to event, which each end with a flush. */
    private class Unpacker : InputStream() {
        private val inflater = Inflater()
        private val rest = ByteArrayOutputStream()
        private var ended = false

        /** Whether a whole event is there to read now. */
        fun add(bytes: ByteArray): Boolean {
            if (ended) return false
            val whole = bytes.endsWithFlush()
            if (whole && rest.size() == 0) {
                inflater.setInput(bytes)
                return true
            }
            rest.write(bytes, 0, bytes.size)
            if (!whole) return false
            inflater.setInput(rest.toByteArray())
            rest.reset()
            return true
        }

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            if (ended) return -1
            while (true) {
                val count = inflater.inflate(buffer, offset, length)
                if (count > 0) return count
                if (inflater.finished() || inflater.needsDictionary()) throw IOException("The stream ended")
                if (inflater.needsInput()) return -1
            }
        }

        fun drain() {
            val buffer = ByteArray(DRAIN_BYTES)
            while (read(buffer, 0, buffer.size) > 0) {
                // Only unpacked, for the events after it.
            }
        }

        /** Frees the memory outside Java's. On the socket's own thread, where everything else here runs. */
        fun end() {
            if (ended) return
            ended = true
            inflater.end()
        }

        private fun ByteArray.endsWithFlush(): Boolean {
            val end = size
            return end >= 4 && this[end - 4].toInt() == 0 && this[end - 3].toInt() == 0 &&
                this[end - 2].toInt() == -1 && this[end - 1].toInt() == -1
        }
    }

    private companion object {
        const val ADDRESS = "wss://gateway.discord.gg"
        const val OPTIONS = "/?encoding=json&v=9&compress=zlib-stream"

        const val OP_EVENT = 0
        const val OP_HEARTBEAT = 1
        const val OP_IDENTIFY = 2
        const val OP_RESUME = 6
        const val OP_RECONNECT = 7
        const val OP_INVALID_SESSION = 9
        const val OP_HELLO = 10
        const val OP_HEARTBEAT_ANSWER = 11

        /**
         * What Discord 126.21 asks for (351) without AUTH_TOKEN_REFRESH (256): with it, Discord may replace the
         * account's login here, and the saved one would stop working.
         */
        const val CAPABILITIES = 95

        /** Members from which on Discord sends no messages of servers that aren't open. 250 is the most it allows. */
        const val BIG_SERVER = 250

        const val NORMAL = 1000

        /** Any code but 1000 and 1001 lets the connection be picked up again. Discord's app uses this one. */
        const val KEEP_SESSION = 4000
        const val LOGGED_OUT = 4004

        /** Wrong shard, version or intents, and too many sessions. */
        val REFUSALS = setOf(4010, 4011, 4012, 4013, 4014, 4015, 4016)

        /** Not authenticated, wrong sequence, timed out. */
        val SESSION_ENDS = setOf(1000, 1001, 4003, 4007, 4009)

        const val FIRST_WAIT_MS = 2_000L
        const val LONGEST_WAIT_MS = 300_000L
        const val MOST_DOUBLINGS = 8
        const val LASTED_MS = 60_000L
        const val DRAIN_BYTES = 8192

        /** Runs [field] with the name of each field of the object, which has to read or skip its value. */
        inline fun JsonReader.eachField(crossinline field: (String) -> Unit) = nextObject { field(it) }

        fun JsonReader.readIds(): List<Long> = nextList { nextLong(0) }
    }
}
