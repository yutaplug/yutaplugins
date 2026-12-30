package com.github.yutaplug.fixes.channelmedia

import com.aliucord.Http
import com.aliucord.Logger
import com.aliucord.Utils
import com.discord.models.domain.ModelUserRelationship
import com.discord.stores.StoreStream
import org.json.JSONArray
import org.json.JSONObject

/**
 * What one tab found so far, newest first, and how to get more: Discord's search by tabs, as newer Discord's own page
 * uses it. Used on the main thread only, apart from the requests.
 */
internal class MediaSearch(private val guildId: Long, private val channelId: Long, val tab: MediaTab) {
    enum class State {
        /** More can be asked for, or already is. */
        MORE,

        /** Discord has to go through the channel first, and is asked again by itself. */
        INDEXING,

        /** Many messages in a row had nothing to show. Goes on when asked to. */
        PAUSED,
        FAILED,
        DONE,
    }

    private class Page(val found: List<Found>, val messages: List<Long>, val cursor: JSONObject?)

    private class Answer(val page: Page?, val waitMillis: Long)

    val items = ArrayList<Found>()

    /** Those of [items] that the media screen can show, which it swipes through. */
    val viewable = ArrayList<Found>()

    var state = State.MORE
        private set

    /** Told when there are more items, or the state changed. */
    var onChange: (() -> Unit)? = null

    private val seen = HashSet<Long>()
    private var cursor: JSONObject? = null
    private var busy = false
    private var closed = false

    /** Pages in a row without anything to show, and times Discord said to wait. */
    private var empty = 0
    private var waits = 0

    /** Gets the next page, unless it's on its way or there's nothing more. */
    fun more() {
        if (state == State.MORE) ask()
    }

    /** Goes on after it stopped by itself. */
    fun again() {
        if (state != State.FAILED && state != State.PAUSED) return
        empty = 0
        waits = 0
        change(State.MORE)
        ask()
    }

    fun close() {
        closed = true
        onChange = null
    }

    private fun ask() {
        if (busy || closed) return
        busy = true
        val from = cursor
        Utils.threadPool.execute {
            val answer = try {
                fetch(from)
            } catch (e: Throwable) {
                logger.error("Couldn't search $channelId for ${tab.query}", e)
                null
            }
            Utils.mainThread.post { take(answer) }
        }
    }

    private fun take(answer: Answer?) {
        busy = false
        if (closed) return
        val page = answer?.page
        when {
            answer == null -> change(State.FAILED)
            page == null -> {
                if (++waits > MAX_WAITS) return change(State.FAILED)
                Utils.mainThread.postDelayed({ if (state == State.INDEXING) ask() }, answer.waitMillis)
                change(State.INDEXING)
            }
            else -> add(page)
        }
    }

    private fun add(page: Page) {
        waits = 0
        val before = cursor
        cursor = page.cursor
        val new = HashSet<Long>()
        for (id in page.messages) if (seen.add(id)) new.add(id)
        val had = items.size
        val people = StoreStream.getUserRelationships().relationships
        for (found in page.found) {
            if (found.message.messageId !in new) continue
            if (people[found.message.sender.id] == ModelUserRelationship.TYPE_BLOCKED) continue
            items.add(found)
            if (found.canView) viewable.add(found)
        }
        empty = if (items.size == had) empty + 1 else 0
        // The same place again would give the same page forever. A page can be empty before the end.
        val end = page.cursor == null || page.cursor.toString() == before?.toString()
        state = if (end) State.DONE else if (empty >= MAX_EMPTY) State.PAUSED else State.MORE
        onChange?.invoke()
        if (state == State.MORE && items.size == had) ask()
    }

    private fun change(to: State) {
        state = to
        onChange?.invoke()
    }

    // region requests

    private fun fetch(from: JSONObject?): Answer {
        val query = JSONObject()
            .put("has", JSONArray(tab.has))
            .put("sort_by", "timestamp")
            .put("sort_order", "desc")
            .put("limit", PAGE)
        if (from != null) query.put("cursor", from)
        val body = JSONObject()
            .put("tabs", JSONObject().put(tab.query, query))
            // The server still leaves these out for people who may not see them.
            .put("include_nsfw", true)
            .put("track_exact_total_hits", false)
        val route = if (guildId == 0L) {
            "/channels/$channelId/messages/search/tabs"
        } else {
            body.put("channel_ids", JSONArray().put(channelId.toString()))
            "/guilds/$guildId/messages/search/tabs"
        }
        return Http.Request.newDiscordRNRequest(route, "POST").use { request ->
            request.setHeader("Content-Type", "application/json").setRequestTimeout(20_000)
            request.executeWithBody(body.toString()).use { response ->
                when (response.statusCode) {
                    202 -> Answer(null, waitOf(JSONObject(response.text()).optDouble("retry_after", 0.0)))
                    429 -> Answer(null, waitOf(request.conn.getHeaderField("Retry-After")?.toDoubleOrNull() ?: 0.0))
                    else -> Answer(pageOf(JSONObject(response.text())), 0L)
                }
            }
        }
    }

    private fun waitOf(seconds: Double): Long = Math.min(60_000L, Math.max(2_000L, Math.ceil(seconds * 1000).toLong()))

    private fun pageOf(answer: JSONObject): Page {
        val result = answer.optJSONObject("tabs")?.optJSONObject(tab.query) ?: throw IllegalStateException("No results in the answer")
        val found = ArrayList<Found>()
        val ids = ArrayList<Long>()
        val groups = result.optJSONArray("messages")
        var i = 0
        while (i < (groups?.length() ?: 0)) {
            val message = groups?.optJSONArray(i++)?.let(::hitOf) ?: continue
            ids.add(message.optString("id").toLongOrNull() ?: continue)
            found.addAll(FoundReader.read(tab, message))
        }
        // An empty one after the last page.
        val next = result.optJSONObject("cursor")?.takeIf { it.length() > 0 }
        return Page(found, ids, next)
    }

    /** The message that was found: older answers had those around it as well. */
    private fun hitOf(group: JSONArray): JSONObject? {
        var i = 0
        while (i < group.length()) {
            val message = group.optJSONObject(i++) ?: continue
            if (message.optBoolean("hit")) return message
        }
        return group.optJSONObject(0)
    }

    // endregion

    private companion object {
        val logger = Logger("Fixes/ChannelMedia")

        /** Messages asked for at once: the most Discord gives. */
        const val PAGE = 25
        const val MAX_WAITS = 5
        const val MAX_EMPTY = 8
    }
}
