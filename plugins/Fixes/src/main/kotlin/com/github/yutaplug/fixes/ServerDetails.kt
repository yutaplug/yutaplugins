package com.github.yutaplug.fixes

import com.aliucord.Http
import com.aliucord.Logger
import com.aliucord.Utils
import org.json.JSONObject

/** What 126.21 leaves out when it reads a server. */
internal class ServerDetails(val features: Set<String>, val showsBoostGoal: Boolean)

/** Asks Discord for a server's [ServerDetails], once per server while the app runs. Used on the main thread only. */
internal object ServerDetailsLoader {
    private const val MAX_SERVERS = 100
    private const val RETRY_AFTER_MS = 5L * 60 * 1000

    private val logger = Logger("Fixes/ServerDetails")

    private val known = object : LinkedHashMap<Long, ServerDetails>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ServerDetails>?) = size > MAX_SERVERS
    }

    /** Who waits for a server that's being asked for. */
    private val waiting = HashMap<Long, MutableMap<String, () -> Unit>>()
    private val failedAt = HashMap<Long, Long>()

    /**
     * The details of [guildId], or null while they aren't there yet: [loaded] then runs once they are (only the last
     * one given by each [owner]), and not at all when Discord doesn't answer.
     */
    fun get(guildId: Long, owner: String, loaded: () -> Unit): ServerDetails? {
        known[guildId]?.let { return it }
        waiting[guildId]?.let {
            it[owner] = loaded
            return null
        }
        val failed = failedAt[guildId]
        if (failed != null && System.currentTimeMillis() - failed < RETRY_AFTER_MS) return null
        waiting[guildId] = hashMapOf(owner to loaded)
        Utils.threadPool.execute {
            val details = try {
                load(guildId)
            } catch (e: Throwable) {
                logger.warn("Couldn't load server $guildId: $e")
                null
            }
            Utils.mainThread.post {
                val callbacks = waiting.remove(guildId)
                if (details == null) {
                    failedAt[guildId] = System.currentTimeMillis()
                } else {
                    failedAt.remove(guildId)
                    known[guildId] = details
                    callbacks?.values?.forEach { it() }
                }
            }
        }
        return null
    }

    private fun load(guildId: Long): ServerDetails =
        Http.Request.newDiscordRNRequest("/guilds/$guildId", "GET").use { request ->
            request.setRequestTimeout(20_000).execute().use { response ->
                if (!response.ok()) throw IllegalStateException("HTTP ${response.statusCode}")
                val json = JSONObject(response.text())
                val features = HashSet<String>()
                val list = json.optJSONArray("features")
                var index = 0
                while (list != null && index < list.length()) features.add(list.optString(index++))
                ServerDetails(features, json.optBoolean("premium_progress_bar_enabled"))
            }
        }
}
