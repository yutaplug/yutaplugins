package com.github.yutaplug.fixes.modernlist

import com.aliucord.Http
import com.aliucord.Logger
import com.aliucord.Utils
import org.json.JSONObject

/**
 * How many members a server has and how many are online, from the request the server's sheet makes, so both show the
 * same. Discord's own count in the app comes with connecting and is only added to and taken from after that, so it
 * drifts away from the real one. Asked for when the server's channel list is shown, and again when that was a while
 * ago. Used on the main thread only.
 */
internal class ServerCounts(private val logger: Logger, private val changed: () -> Unit) {
    /** Both 0 until Discord answers. */
    data class Counts(val members: Int, val online: Int)

    private class Known(val counts: Counts, val askedAt: Long)

    private val known = object : LinkedHashMap<Long, Known>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Known>?) = size > MAX_SERVERS
    }

    /** The last known counts, or zeros. Asks for them when missing or old; [changed] then runs if they're others. */
    fun of(guildId: Long): Counts {
        val last = known[guildId]
        val now = System.currentTimeMillis()
        if (last != null && now - last.askedAt < FRESH_MS) return last.counts
        // Saved before the answer too: the list is made again many times meanwhile. Also the wait after a failure.
        known[guildId] = Known(last?.counts ?: NONE, now)
        Utils.threadPool.execute {
            val counts = try {
                load(guildId)
            } catch (e: Throwable) {
                logger.warn("Couldn't load the member counts of server $guildId: $e")
                return@execute
            }
            Utils.mainThread.post {
                if (known[guildId]?.counts != counts) {
                    known[guildId] = Known(counts, now)
                    changed()
                }
            }
        }
        return last?.counts ?: NONE
    }

    private fun load(guildId: Long): Counts =
        Http.Request.newDiscordRNRequest("/guilds/$guildId/preview", "GET").use { request ->
            request.setRequestTimeout(20_000).execute().use { response ->
                if (!response.ok()) throw IllegalStateException("HTTP ${response.statusCode}")
                val preview = JSONObject(response.text())
                Counts(preview.optInt("approximate_member_count"), preview.optInt("approximate_presence_count"))
            }
        }

    private companion object {
        val NONE = Counts(0, 0)
        const val MAX_SERVERS = 100
        const val FRESH_MS = 5L * 60 * 1000
    }
}
