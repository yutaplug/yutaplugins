package com.github.yutaplug.fixes.modernlist

import com.aliucord.Http
import com.aliucord.Logger
import com.aliucord.Utils
import org.json.JSONObject

/**
 * How many members of a server are online. Discord only sends it with the member list, so it's asked for when the
 * server's channel list is shown, and again when that was a while ago. Used on the main thread only.
 */
internal class OnlineCounts(private val logger: Logger, private val changed: () -> Unit) {
    /** [count] is 0 until Discord answers. */
    private class Known(val count: Int, val askedAt: Long)

    private val known = object : LinkedHashMap<Long, Known>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Known>?) = size > MAX_SERVERS
    }

    /** The last known count, or 0. Asks for it when it's missing or old; [changed] then runs if it's another one. */
    fun of(guildId: Long): Int {
        val last = known[guildId]
        val now = System.currentTimeMillis()
        if (last != null && now - last.askedAt < FRESH_MS) return last.count
        // Saved before the answer too: the list is made again many times meanwhile. Also the wait after a failure.
        known[guildId] = Known(last?.count ?: 0, now)
        Utils.threadPool.execute {
            val count = try {
                load(guildId)
            } catch (e: Throwable) {
                logger.warn("Couldn't load the online count of server $guildId: $e")
                return@execute
            }
            Utils.mainThread.post {
                if (known[guildId]?.count != count) {
                    known[guildId] = Known(count, now)
                    changed()
                }
            }
        }
        return last?.count ?: 0
    }

    private fun load(guildId: Long): Int =
        Http.Request.newDiscordRNRequest("/guilds/$guildId?with_counts=true", "GET").use { request ->
            request.setRequestTimeout(20_000).execute().use { response ->
                if (!response.ok()) throw IllegalStateException("HTTP ${response.statusCode}")
                JSONObject(response.text()).optInt("approximate_presence_count")
            }
        }

    private companion object {
        const val MAX_SERVERS = 100
        const val FRESH_MS = 5L * 60 * 1000
    }
}
