package com.github.yutaplug.fixes.signin

import f0.x
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * One try at a QR login, on the side that wants to be logged in (docs.discord.food: Remote Authentication, Desktop):
 * Discord hands out a link, someone opens or scans it in the official app and approves it there, and Discord sends a
 * ticket for a token made for this app.
 *
 * [onEvent] is called on background threads, and never again after [close] or after an event that ends the try
 * (everything but [Event.Code] and [Event.Scanned]).
 */
internal class RemoteAuthSocket(onEvent: (Event) -> Unit) : WebSocketListener() {
    sealed class Event {
        class Code(val link: String) : Event()

        class Scanned(val username: String?) : Event()

        class Approved(val ticket: String, val keys: RemoteAuthKeys) : Event()

        /** Refused in the app. */
        object Declined : Event()

        /** The code got too old, after about two minutes. */
        object Expired : Event()

        class Failed(val reason: String) : Event()
    }

    private var onEvent: ((Event) -> Unit)? = onEvent
    private var socket: WebSocket? = null
    private var heart: ScheduledThreadPoolExecutor? = null
    private var keys: RemoteAuthKeys? = null
    private var unanswered = false

    /** Connects. Not on the main thread: making a client reads the phone's certificates. */
    fun open() {
        val request = Request.a().f(ADDRESS).b("Origin", "https://discord.com").a()
        val opened = x().g(request, this)
        val late = synchronized(this) {
            socket = opened
            onEvent == null
        }
        if (late) opened.e(NORMAL, null)
    }

    /** Ends the try without another event. */
    fun close() {
        end(null)
    }

    private fun end(event: Event?) {
        val tell: ((Event) -> Unit)?
        val open: WebSocket?
        synchronized(this) {
            tell = onEvent
            onEvent = null
            open = socket
            socket = null
            heart?.shutdownNow()
            heart = null
        }
        try {
            open?.e(NORMAL, null)
        } catch (_: Exception) {
            // Closed already.
        }
        if (event != null) tell?.invoke(event)
    }

    private fun tell(event: Event) {
        synchronized(this) { onEvent }?.invoke(event)
    }

    override fun onMessage(webSocket: WebSocket, text: String) {
        try {
            handle(webSocket, JSONObject(text))
        } catch (e: Exception) {
            // Only the kind of error: a message could have a piece of what Discord sent.
            end(Event.Failed("Discord's answer couldn't be read (${e.javaClass.simpleName})."))
        }
    }

    private fun handle(webSocket: WebSocket, message: JSONObject) {
        when (message.optString("op")) {
            "hello" -> {
                val made = RemoteAuthKeys()
                keys = made
                startHeart(webSocket, message.getLong("heartbeat_interval"))
                webSocket.a(JSONObject().put("op", "init").put("encoded_public_key", made.encodedPublicKey).toString())
            }
            "nonce_proof" -> {
                val proof = keys!!.prove(message.getString("encrypted_nonce"))
                webSocket.a(JSONObject().put("op", "nonce_proof").put("nonce", proof).toString())
            }
            "pending_remote_init" -> {
                val fingerprint = message.getString("fingerprint")
                if (fingerprint == keys!!.fingerprint) {
                    tell(Event.Code(LINK + fingerprint))
                } else {
                    end(Event.Failed("Discord's code didn't match this phone's key."))
                }
            }
            "pending_ticket" -> {
                val payload = keys!!.decryptText(message.getString("encrypted_user_payload"))
                tell(Event.Scanned(RemoteAuthKeys.usernameOf(payload)))
            }
            "pending_login" -> end(Event.Approved(message.getString("ticket"), keys!!))
            "cancel" -> end(Event.Declined)
            "heartbeat_ack" -> synchronized(this) { unanswered = false }
        }
    }

    private fun startHeart(webSocket: WebSocket, interval: Long) {
        synchronized(this) {
            if (onEvent == null || heart != null) return
            val beat = Runnable {
                val dead = synchronized(this) {
                    val was = unanswered
                    unanswered = true
                    was
                }
                if (dead) end(Event.Failed(LOST)) else webSocket.a("{\"op\":\"heartbeat\"}")
            }
            heart = ScheduledThreadPoolExecutor(1).apply {
                scheduleAtFixedRate(beat, interval, interval, TimeUnit.MILLISECONDS)
            }
        }
    }

    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
        end(if (code == TIMED_OUT) Event.Expired else Event.Failed("Discord closed the connection ($code)."))
    }

    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
        end(Event.Failed(LOST))
    }

    companion object {
        const val LINK = "https://discord.com/ra/"
        private const val ADDRESS = "wss://remote-auth-gateway.discord.gg/?v=2"
        private const val LOST = "The connection to Discord was lost."
        private const val NORMAL = 1000
        private const val TIMED_OUT = 4003
    }
}
