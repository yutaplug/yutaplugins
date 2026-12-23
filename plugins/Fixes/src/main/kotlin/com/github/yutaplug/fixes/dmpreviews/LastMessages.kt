package com.github.yutaplug.fixes.dmpreviews

import android.os.SystemClock
import com.aliucord.Http
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.utils.GsonUtils
import com.aliucord.utils.GsonUtils.fromJson
import com.discord.models.message.Message
import org.json.JSONArray
import org.json.JSONObject
import com.discord.api.message.Message as ApiMessage

/**
 * The last message of each DM and group. 126.21 only knows its id until the chat is opened, so the messages of the DMs
 * that are on screen are asked for together (`POST /channels/preload-messages`), and kept up to date by what the
 * gateway sends. Only used on the main thread. [changed] gets the ids of channels with another message.
 */
internal class LastMessages(private val logger: Logger, private val changed: (Set<Long>) -> Unit) {
    private class Known {
        var message: Message? = null

        /** The newest message id Discord was asked about, so a DM whose last message was deleted isn't asked forever. */
        var asked = 0L
    }

    /** By channel id. */
    private val known = object : LinkedHashMap<Long, Known>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Known>?) = size > MOST_KEPT
    }

    /** Channels to ask for, with the id of the last message they should have. */
    private val wanted = LinkedHashMap<Long, Long>()

    /**
     * Channels to ask for one by one. Discord's answer for many at once leaves out some DMs that do have messages, and
     * a deleted message's channel needs the one before it.
     */
    private val alone = LinkedHashSet<Long>()
    private var asksSoon = false

    /** A request is on its way. */
    private var asking = false
    private var waitUntil = 0L

    /** Requests in a row that failed, other than for being too many. */
    private var failures = 0

    /** Raised when the fix stops, so answers that come after it are dropped. */
    private var round = 0

    private val askSoon = Runnable {
        asksSoon = false
        ask()
        if (!asking) askAlone()
    }

    /** The channel's last message, or null while it isn't known: then it's asked for. [newestId] is 0 without one. */
    fun of(channelId: Long, newestId: Long): Message? {
        val entry = known[channelId]
        val message = entry?.message
        if (newestId != 0L && (message?.id ?: 0L) < newestId && (entry?.asked ?: 0L) < newestId) {
            wanted[channelId] = newestId
            plan()
        }
        return message
    }

    /** One request at a time: scrolling fills in new rows all the time, and Discord refuses too many requests. */
    private fun plan() {
        if (asksSoon || asking || (wanted.isEmpty() && alone.isEmpty())) return
        asksSoon = true
        Utils.mainThread.postDelayed(askSoon, Math.max(GATHER_MS, waitUntil - SystemClock.uptimeMillis()))
    }

    fun clear() {
        round++
        Utils.mainThread.removeCallbacks(askSoon)
        asksSoon = false
        asking = false
        failures = 0
        waitUntil = 0L
        wanted.clear()
        alone.clear()
        known.clear()
    }

    fun onCreated(message: ApiMessage) {
        if (keep(Message(message))) changed(setOf(message.g()))
    }

    fun onUpdated(message: ApiMessage) {
        val entry = known[message.g()] ?: return
        val old = entry.message ?: return
        if (old.id != message.o()) return
        // Only has what changed.
        entry.message = old.merge(message)
        changed(setOf(message.g()))
    }

    fun onDeleted(channelId: Long, ids: List<Long>) {
        val entry = known[channelId] ?: return
        val message = entry.message ?: return
        if (message.id !in ids) return
        entry.message = null
        entry.asked = Math.max(entry.asked, message.id)
        changed(setOf(channelId))
        alone.add(channelId)
        plan()
    }

    /** Asks for the next of [alone]. */
    private fun askAlone() {
        val channel = alone.firstOrNull() ?: return
        alone.remove(channel)
        asking = true
        val started = round
        Utils.threadPool.execute {
            var found = emptyList<Message>()
            var failure: Throwable? = null
            try {
                found = request("/channels/$channel/messages?limit=1", "GET", null)
            } catch (e: Throwable) {
                failure = e
                if (e !is TooManyRequests) logger.error("Couldn't load a DM's last message", e)
            }
            Utils.mainThread.post {
                if (started != round) return@post
                asking = false
                waitUntil = SystemClock.uptimeMillis() + ((failure as? TooManyRequests)?.waitMs ?: BETWEEN_MS)
                when (failure) {
                    null -> take(found)
                    is TooManyRequests -> alone.add(channel)
                    // Discord won't give this one.
                    is Http.HttpException -> {}
                    // No internet: asked for again once its row is filled in.
                    else -> known[channel]?.asked = 0L
                }
                plan()
            }
        }
    }

    private fun ask() {
        val channels = LinkedHashMap<Long, Long>()
        val each = wanted.entries.iterator()
        while (each.hasNext() && channels.size < MOST_ASKED) {
            val (channel, newest) = each.next()
            if ((known[channel]?.message?.id ?: 0L) < newest) channels[channel] = newest
            each.remove()
        }
        if (channels.isEmpty()) return
        asking = true
        // Before the answer: rows are filled in again meanwhile.
        for ((channel, newest) in channels) entryOf(channel).asked = newest
        val started = round
        Utils.threadPool.execute {
            try {
                val ids = JSONArray()
                for (channel in channels.keys) ids.put(channel.toString())
                val found = request("/channels/preload-messages", "POST", JSONObject().put("channel_ids", ids))
                Utils.mainThread.post {
                    if (started != round) return@post
                    asking = false
                    failures = 0
                    waitUntil = SystemClock.uptimeMillis() + BETWEEN_MS
                    take(found)
                    for ((channel, newest) in channels) if ((known[channel]?.message?.id ?: 0L) < newest) alone.add(channel)
                    plan()
                }
            } catch (e: Throwable) {
                if (e !is TooManyRequests) logger.error("Couldn't load the DMs' last messages", e)
                Utils.mainThread.post { if (started == round) askAgain(channels, (e as? TooManyRequests)?.waitMs) }
            }
        }
    }

    /** [refusedForMs] is how long Discord said to wait after too many requests, or null when something else failed. */
    private fun askAgain(channels: Map<Long, Long>, refusedForMs: Long?) {
        asking = false
        if (refusedForMs == null) failures++
        waitUntil = SystemClock.uptimeMillis() + (refusedForMs ?: RETRY_MS)
        for ((channel, newest) in channels) {
            known[channel]?.let { if (it.asked == newest) it.asked = 0L }
            // After a few failures (no internet), only once their rows are filled in again.
            if (failures < MOST_FAILURES && (wanted[channel] ?: 0L) < newest) wanted[channel] = newest
        }
        plan()
    }

    private fun take(messages: List<Message>) {
        val new = HashSet<Long>()
        for (message in messages) if (keep(message)) new.add(message.channelId)
        if (new.isNotEmpty()) changed(new)
    }

    /** False when a newer one is known already. */
    private fun keep(message: Message): Boolean {
        val entry = entryOf(message.channelId)
        if ((entry.message?.id ?: 0L) > message.id) return false
        entry.message = message
        return true
    }

    private fun entryOf(channelId: Long): Known = known[channelId] ?: Known().also { known[channelId] = it }

    private fun request(route: String, method: String, body: JSONObject?): List<Message> =
        Http.Request.newDiscordRNRequest(route, method).use { request ->
            val response = if (body == null) {
                request.execute()
            } else {
                request.setHeader("Content-Type", "application/json")
                request.executeWithBody(body.toString())
            }
            if (response.statusCode == 429) throw TooManyRequests(waitOf(request))
            response.assertOk()
            GsonUtils.gsonRestApi.fromJson(response.text(), Array<ApiMessage>::class.java).map { Message(it) }
        }

    private class TooManyRequests(val waitMs: Long) : Exception("Discord got too many requests")

    /** Discord's `retry_after`, in seconds, with a little added. */
    private fun waitOf(request: Http.Request): Long {
        val seconds = try {
            JSONObject(request.conn.errorStream.bufferedReader().use { it.readText() }).getDouble("retry_after")
        } catch (_: Exception) {
            return RETRY_MS
        }
        return (seconds * 1000).toLong() + BETWEEN_MS
    }

    private companion object {
        /** Discord's most channels per request. */
        const val MOST_ASKED = 100
        const val MOST_KEPT = 300

        /** The rows of a list are filled in one after another. */
        const val GATHER_MS = 60L

        /** Between an answer and the next request. */
        const val BETWEEN_MS = 300L
        const val MOST_FAILURES = 3
        const val RETRY_MS = 30_000L
    }
}
