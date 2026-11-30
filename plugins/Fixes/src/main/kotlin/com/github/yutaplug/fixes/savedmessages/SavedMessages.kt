package com.github.yutaplug.fixes.savedmessages

import android.os.Handler
import android.os.Looper
import com.aliucord.Http
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.api.GatewayAPI
import com.google.gson.JsonObject
import com.aliucord.utils.SerializedName
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * One message saved to your account. Newer Discord saves a message either as a bookmark or, with [dueAt], as a
 * reminder; it's one record either way, so removing either removes both. [message] is the raw message, when
 * Discord sent it; [author] and [preview] come from it or from Discord's summaries.
 */
internal data class SavedMessage(
    val channelId: Long,
    val messageId: Long,
    val guildId: Long,
    val savedAt: Long,
    val dueAt: Long,
    val author: String?,
    val preview: String?,
    val message: JSONObject?,
) {
    val key get() = keyOf(channelId, messageId)
    val isReminder get() = dueAt > 0L

    companion object {
        fun keyOf(channelId: Long, messageId: Long) = "$channelId:$messageId"
    }
}

/**
 * Your saved messages (bookmarks and reminders), kept in sync with Discord's saved messages API
 * (`/users/@me/saved-messages`) and its SAVED_MESSAGE_CREATE / SAVED_MESSAGE_DELETE gateway events, so they match
 * the official apps. Shared by the bookmarks and reminders fixes: it listens to the gateway while either is on.
 */
internal object SavedMessages {
    private val logger = Logger("Fixes/SavedMessages")
    private val main = Handler(Looper.getMainLooper())
    private val saved = ConcurrentHashMap<String, SavedMessage>()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private val users = HashSet<Any>()

    @Volatile var loaded = false
        private set

    @Volatile private var loadedAt = 0L

    /** The two events' payloads (only this store uses this class, so its gateway listeners are found by it). */
    class SavedEvent(
        @SerializedName("save_data") val saveData: JsonObject? = null,
        @SerializedName("message") val message: JsonObject? = null,
        @SerializedName("channel_id") val channelId: String? = null,
        @SerializedName("message_id") val messageId: String? = null,
    ) {
        fun toJson(): JSONObject {
            val json = JSONObject()
            saveData?.let { json.put("save_data", JSONObject(it.toString())) }
            message?.let { json.put("message", JSONObject(it.toString())) }
            channelId?.let { json.put("channel_id", it) }
            messageId?.let { json.put("message_id", it) }
            return json
        }
    }

    // region users

    /** Starts listening for [user] (a fix); the first user loads the list and listens to the gateway. */
    fun use(user: Any) {
        val first = synchronized(users) { users.add(user) && users.size == 1 }
        if (!first) return
        GatewayAPI.onEvent(EVENT_CREATE, SavedEvent::class.java) { onSavedEvent(it.toJson()) }
        GatewayAPI.onEvent(EVENT_DELETE, SavedEvent::class.java) { onDeletedEvent(it.toJson()) }
        refreshInBackground()
    }

    /** Stops listening for [user]; after the last one, the list is forgotten. */
    fun release(user: Any) {
        val last = synchronized(users) { users.remove(user) && users.isEmpty() }
        if (!last) return
        removeGatewayListeners()
        saved.clear()
        loaded = false
        loadedAt = 0L
    }

    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    /** Listeners run on the main thread. */
    private fun changed() {
        main.post { for (listener in listeners) listener() }
    }

    private fun removeGatewayListeners() {
        try {
            val list = GatewayAPI::class.java.getMethod("getRegisteredEventListeners").invoke(GatewayAPI) as MutableList<*>
            val getType = Class.forName("com.aliucord.api.GatewayAPI\$RegisteredEventListener").getMethod("getType")
            list.removeAll { it != null && getType.invoke(it) == SavedEvent::class.java }
        } catch (e: Throwable) {
            logger.error("Couldn't remove the gateway listeners", e)
        }
    }

    // endregion

    // region reading

    fun get(channelId: Long, messageId: Long): SavedMessage? = saved[SavedMessage.keyOf(channelId, messageId)]

    /** Bookmarks and reminders, most recently saved first. */
    fun all(): List<SavedMessage> = saved.values.sortedByDescending { it.savedAt }

    /** Reminders only, soonest first. */
    fun reminders(): List<SavedMessage> = saved.values.filter { it.isReminder }.sortedBy { it.dueAt }

    fun refreshInBackground(maxAgeMs: Long = 0L, done: (Boolean) -> Unit = {}) {
        Utils.threadPool.execute {
            val ok = refresh(maxAgeMs)
            main.post { done(ok) }
        }
    }

    private val refreshLock = Any()

    /**
     * Reloads the list unless it was loaded in the last [maxAgeMs]. Blocking. One load at a time: the bookmarks and
     * reminders fixes (and their menus) ask at the same moments, and two loads at once got rate limited by Discord.
     * A caller that waited for another's load uses that one.
     */
    fun refresh(maxAgeMs: Long = 0L): Boolean {
        val asked = System.currentTimeMillis()
        synchronized(refreshLock) {
            if (loaded && loadedAt >= asked) return true
            if (maxAgeMs > 0 && loaded && System.currentTimeMillis() - loadedAt < maxAgeMs) return true
            return load()
        }
    }

    /** Why the last load failed, for the message shown to the user; null after a successful one. */
    @Volatile var lastError: String? = null
        private set

    private fun load(): Boolean {
        return try {
            val answer = request("/users/@me/saved-messages", "GET", null).trim()
            // Documented as { "results": [...] }; a bare array is read too, in case Discord drops the wrapper.
            val results = if (answer.startsWith("[")) {
                JSONArray(answer)
            } else {
                JSONObject(answer).optJSONArray("results") ?: JSONArray()
            }
            val fresh = HashMap<String, SavedMessage>()
            var skipped = 0
            var i = 0
            while (i < results.length()) {
                // One odd entry (a deleted channel's message, a new field) mustn't lose every other bookmark.
                try {
                    parse(results.optJSONObject(i))?.let { fresh[it.key] = it } ?: skipped++
                } catch (e: Throwable) {
                    skipped++
                    logger.error("Couldn't read saved message $i", e)
                }
                i++
            }
            if (skipped > 0) logger.warn("Skipped $skipped of ${results.length()} saved messages")
            saved.keys.retainAll(fresh.keys)
            saved.putAll(fresh)
            loaded = true
            loadedAt = System.currentTimeMillis()
            lastError = null
            changed()
            fillMissingMessages()
            true
        } catch (e: Throwable) {
            lastError = e.message ?: e.javaClass.simpleName
            logger.error("Couldn't load your saved messages", e)
            false
        }
    }

    /** Messages already looked for and not found (deleted, or in a channel you can't see anymore). */
    private val unavailable = java.util.Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())

    /**
     * Discord's list can leave out a saved message's message (`message` is nullable, often for older ones), and
     * without it a bookmark can't be drawn. Each missing one is fetched from its channel (the message and the one
     * before it, since that's what `around` returns), one at a time. Runs on the loading thread.
     */
    private fun fillMissingMessages() {
        var filled = 0
        for (item in saved.values.toList()) {
            if (item.message != null || item.key in unavailable) continue
            val found = try {
                val answer = request("/channels/${item.channelId}/messages?around=${item.messageId}&limit=2", "GET", null)
                val messages = JSONArray(answer)
                var match: JSONObject? = null
                var i = 0
                while (i < messages.length()) {
                    val message = messages.optJSONObject(i++) ?: continue
                    if (message.optString("id") == item.messageId.toString()) match = message
                }
                match
            } catch (e: Throwable) {
                // No access to the channel (or it's gone) answers with an error too; it's not asked about again.
                logger.warn("Couldn't fetch saved message ${item.key}: ${e.message}")
                unavailable.add(item.key)
                continue
            }
            if (found == null) {
                unavailable.add(item.key)
                continue
            }
            val current = saved[item.key] ?: continue
            saved[item.key] = current.copy(
                message = found,
                author = current.author ?: found.optJSONObject("author")?.optString("username")?.takeIf { it.isNotEmpty() },
                preview = current.preview ?: previewOf(found),
            )
            if (++filled % 5 == 0) changed()
        }
        if (filled > 0) changed()
    }

    // endregion

    // region changes

    /**
     * Saves a message, as a bookmark ([dueAt] 0) or a reminder. [known] fills in the author, preview and message
     * when Discord's answer leaves them out. Blocking; throws with Discord's message on failure.
     */
    fun save(channelId: Long, messageId: Long, guildId: Long, dueAt: Long, known: SavedMessage?) {
        val body = JSONObject().put("due_at", if (dueAt > 0L) formatDate(dueAt) else JSONObject.NULL)
        val answer = request("/users/@me/saved-messages/$channelId/$messageId", "PUT", body)
        val parsed = try {
            parse(JSONObject(answer))
        } catch (_: Throwable) {
            null
        }
        val previous = saved[SavedMessage.keyOf(channelId, messageId)]
        val item = SavedMessage(
            channelId,
            messageId,
            parsed?.guildId?.takeIf { it != 0L } ?: guildId,
            parsed?.savedAt?.takeIf { it > 0L } ?: previous?.savedAt ?: System.currentTimeMillis(),
            if (dueAt > 0L) parsed?.dueAt?.takeIf { it > 0L } ?: dueAt else 0L,
            parsed?.author ?: known?.author ?: previous?.author,
            parsed?.preview ?: known?.preview ?: previous?.preview,
            parsed?.message ?: known?.message ?: previous?.message,
        )
        saved[item.key] = item
        changed()
    }

    /** Unsaves a message (its bookmark and its reminder). Blocking; throws on failure. */
    fun remove(channelId: Long, messageId: Long) {
        request("/users/@me/saved-messages/$channelId/$messageId", "DELETE", null)
        if (saved.remove(SavedMessage.keyOf(channelId, messageId)) != null) changed()
    }

    /** SAVED_MESSAGE_CREATE: saved, or its reminder changed, maybe on another device. */
    private fun onSavedEvent(payload: JSONObject) {
        try {
            val item = parse(payload) ?: return
            val previous = saved[item.key]
            saved[item.key] = item.copy(
                author = item.author ?: previous?.author,
                preview = item.preview ?: previous?.preview,
                message = item.message ?: previous?.message,
            )
            changed()
        } catch (e: Throwable) {
            logger.error("Couldn't read $EVENT_CREATE", e)
        }
    }

    /** SAVED_MESSAGE_DELETE */
    private fun onDeletedEvent(payload: JSONObject) {
        try {
            val data = payload.optJSONObject("save_data") ?: payload
            val channelId = data.optString("channel_id").toLongOrNull() ?: return
            val messageId = data.optString("message_id").toLongOrNull() ?: return
            if (saved.remove(SavedMessage.keyOf(channelId, messageId)) != null) changed()
        } catch (e: Throwable) {
            logger.error("Couldn't read $EVENT_DELETE", e)
        }
    }

    // endregion

    // region parsing

    private fun parse(item: JSONObject?): SavedMessage? {
        item ?: return null
        val data = item.optJSONObject("save_data") ?: return null
        val channelId = data.optString("channel_id").toLongOrNull() ?: return null
        val messageId = data.optString("message_id").toLongOrNull() ?: return null
        val message = item.optJSONObject("message")
        val author = message?.optJSONObject("author")?.let { user ->
            user.optString("global_name").takeIf { !user.isNull("global_name") && it.isNotEmpty() }
                ?: user.optString("username").takeIf { it.isNotEmpty() }
        } ?: data.optString("author_summary").takeIf { it.isNotEmpty() }
        return SavedMessage(
            channelId,
            messageId,
            data.optString("guild_id").toLongOrNull() ?: 0L,
            parseDate(data.optString("saved_at").takeIf { !data.isNull("saved_at") }),
            parseDate(data.optString("due_at").takeIf { !data.isNull("due_at") }),
            author,
            message?.let(::previewOf) ?: data.optString("message_summary").takeIf { it.isNotEmpty() },
            message,
        )
    }

    /** A one-line preview of a raw message. */
    private fun previewOf(message: JSONObject): String? {
        val content = message.optString("content").replace('\n', ' ').trim()
        if (content.isNotEmpty()) return content
        val attachments = message.optJSONArray("attachments")?.length() ?: 0
        if (attachments > 0) return if (attachments == 1) "Attachment" else "$attachments attachments"
        if ((message.optJSONArray("embeds")?.length() ?: 0) > 0) return "Embed"
        if ((message.optJSONArray("sticker_items")?.length() ?: 0) > 0) return "Sticker"
        return null
    }

    /** Discord's ISO 8601 timestamps, like `2025-01-01T09:00:00.000000+00:00`. */
    fun parseDate(value: String?): Long {
        if (value == null || value.length < 19) return 0L
        return try {
            val format = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.ROOT)
            format.timeZone = TimeZone.getTimeZone("UTC")
            var millis = format.parse(value.substring(0, 19))?.time ?: return 0L
            var rest = value.substring(19)
            if (rest.startsWith(".")) {
                var end = 1
                while (end < rest.length && rest[end].isDigit()) end++
                millis += (rest.substring(1, end) + "000").substring(0, 3).toLong()
                rest = rest.substring(end)
            }
            if (rest.length >= 6 && (rest[0] == '+' || rest[0] == '-')) {
                val offset = (rest.substring(1, 3).toInt() * 60 + rest.substring(4, 6).toInt()) * 60_000L
                millis -= if (rest[0] == '+') offset else -offset
            }
            millis
        } catch (_: Throwable) {
            0L
        }
    }

    private fun formatDate(millis: Long): String {
        val format = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.ROOT)
        format.timeZone = TimeZone.getTimeZone("UTC")
        return format.format(Date(millis))
    }

    // endregion

    /** [send], tried again after the wait Discord asks for when it rate limits (up to 3 times). */
    private fun request(path: String, method: String, body: JSONObject?): String {
        var attempt = 0
        while (true) {
            try {
                return send(path, method, body)
            } catch (limited: RateLimited) {
                if (++attempt > 3) throw IllegalStateException("You are being rate limited.")
                Thread.sleep(limited.waitMs)
            }
        }
    }

    private class RateLimited(val waitMs: Long) : Exception()

    private fun send(path: String, method: String, body: JSONObject?): String {
        Http.Request.newDiscordRNRequest(path, method).use { request ->
            request.setRequestTimeout(15_000)
            val response = if (body != null) {
                request.setHeader("Content-Type", "application/json").executeWithBody(body.toString())
            } else {
                request.execute()
            }
            response.use {
                if (it.ok()) return if (it.statusCode == 204) "" else it.text()
                // Response.text() refuses non-2xx answers, so Discord's error is read from the error stream.
                val error = try {
                    request.conn.errorStream?.bufferedReader()?.use { reader -> reader.readText() }
                } catch (_: Throwable) {
                    null
                }
                if (it.statusCode == 429) {
                    val seconds = try {
                        JSONObject(error ?: "").optDouble("retry_after", 1.0)
                    } catch (_: Throwable) {
                        1.0
                    }
                    throw RateLimited(Math.min(10_000L, (seconds * 1000).toLong() + 100L))
                }
                logger.warn("$method $path failed with HTTP ${it.statusCode}: $error")
                val message = try {
                    JSONObject(error ?: "").optString("message").takeIf { text -> text.isNotEmpty() }
                } catch (_: Throwable) {
                    null
                }
                throw IllegalStateException(message ?: "HTTP ${it.statusCode}")
            }
        }
    }

    private const val EVENT_CREATE = "SAVED_MESSAGE_CREATE"
    private const val EVENT_DELETE = "SAVED_MESSAGE_DELETE"
}
