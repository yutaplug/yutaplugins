package com.github.yutaplug.fixes.profileboard

import com.aliucord.Http
import com.aliucord.Logger
import com.aliucord.Utils
import org.json.JSONArray

/**
 * A game's name, square icon and portrait cover (the box art Discord shows on boards: the game catalog's cover, else
 * the application's cover image). [art] is the cover when there is one, else the icon.
 */
internal class GameInfo(val name: String, val iconUrl: String?, val coverUrl: String?) {
    val art: String? get() = coverUrl ?: iconUrl
}

/**
 * Game names and icons by application id, looked up in batches of up to 25: Discord's game catalog (`GET /games`,
 * docs.discord.food: List Games), and its public application list (`GET /applications/public`) for what that
 * doesn't know or when it refuses. Lookups run off the main thread; the cache is read and written on the main
 * thread only. Bounded, and cleared when the last fix that uses it stops.
 */
internal object GameCatalog {
    private val logger = Logger("Fixes/ProfileBoard")

    private val known = object : LinkedHashMap<Long, GameInfo>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, GameInfo>?) = size > MAX_GAMES
    }
    private val asking = HashSet<Long>()

    /** When a game couldn't be found, so a profile reopened right away doesn't ask again. */
    private val missedAt = HashMap<Long, Long>()

    /** Told (main thread) after a lookup brought something new, by the fix that listens. */
    private val listeners = HashMap<String, () -> Unit>()

    /** Main thread, or a fix's start. */
    fun listen(owner: String, onFound: () -> Unit) {
        synchronized(listeners) { listeners[owner] = onFound }
    }

    /** Forgets the games once no fix uses them anymore. */
    fun stop(owner: String) {
        val unused = synchronized(listeners) {
            listeners.remove(owner)
            listeners.isEmpty()
        }
        if (unused) Utils.mainThread.post { if (synchronized(listeners) { listeners.isEmpty() }) clear() }
    }

    fun get(id: Long): GameInfo? = known[id]

    /** Looks up the [ids] not known yet, unless already being looked up or recently not found. Main thread. */
    fun want(ids: Collection<Long>) {
        val now = System.currentTimeMillis()
        val missing = ids.filter { id ->
            !known.containsKey(id) && !asking.contains(id) && (missedAt[id]?.let { now - it > RETRY_MS } ?: true)
        }.distinct()
        if (missing.isEmpty()) return
        asking.addAll(missing)
        Utils.threadPool.execute { lookUp(missing) }
    }

    private fun lookUp(ids: List<Long>) {
        val found = HashMap<Long, GameInfo>()
        var start = 0
        while (start < ids.size) {
            val batch = ids.subList(start, Math.min(start + BATCH, ids.size))
            start += BATCH
            try {
                read(fetch("/games", "game_ids", batch), "icon_hash", "cover_image_hash", found)
            } catch (e: Throwable) {
                logger.warn("Game catalog lookup failed: ${e.message}")
            }
            val rest = batch.filter { !found.containsKey(it) }
            if (rest.isEmpty()) continue
            try {
                read(fetch("/applications/public", "application_ids", rest), "icon", "cover_image", found)
            } catch (e: Throwable) {
                logger.warn("Application lookup failed: ${e.message}")
            }
        }
        Utils.mainThread.post {
            val now = System.currentTimeMillis()
            for (id in ids) {
                asking.remove(id)
                val info = found[id]
                if (info != null) {
                    known[id] = info
                    missedAt.remove(id)
                } else {
                    if (missedAt.size >= MAX_GAMES) missedAt.clear()
                    missedAt[id] = now
                }
            }
            if (found.isNotEmpty()) for (listener in synchronized(listeners) { ArrayList(listeners.values) }) listener()
        }
    }

    private fun fetch(route: String, param: String, ids: List<Long>): JSONArray {
        val query = ids.joinToString("&") { "$param=$it" }
        return Http.Request.newDiscordRNRequest("$route?$query", "GET").use { request ->
            request.setRequestTimeout(15_000)
            val response = request.execute()
            if (!response.ok()) throw IllegalStateException("HTTP ${response.statusCode}")
            JSONArray(response.text())
        }
    }

    /**
     * Each entry's id, name, icon and cover: the hashes under [iconField] and [coverField], and the catalog's own
     * cover link (`supplemental_game_data.cover_image_url`) first when there is one.
     */
    private fun read(list: JSONArray, iconField: String, coverField: String, into: MutableMap<Long, GameInfo>) {
        var i = 0
        while (i < list.length()) {
            val app = list.optJSONObject(i++) ?: continue
            val id = app.optString("id").toLongOrNull() ?: continue
            val name = app.optString("name").trim()
            if (name.isEmpty()) continue
            val icon = text(app, iconField)?.let { "https://cdn.discordapp.com/app-icons/$id/$it.png?size=128" }
            val cover = mediaCover(id, app.optJSONObject("media")?.optJSONObject("cover"))
                ?: app.optJSONObject("supplemental_game_data")?.let { text(it, "cover_image_url") }
                ?: text(app, coverField)?.let { "https://cdn.discordapp.com/app-icons/$id/$it.png?size=300&keep_aspect_ratio=true" }
            into[id] = GameInfo(name, icon, cover)
        }
    }

    /**
     * The game's box art as Discord's client finds it: the catalog's `media.cover`, either a hash of a game asset
     * (kept at its own, portrait, shape) or a link.
     */
    private fun mediaCover(id: Long, cover: org.json.JSONObject?): String? {
        val value = cover?.let { text(it, "value") } ?: return null
        return when (cover.optString("type")) {
            "hash" -> "https://cdn.discordapp.com/app-icons/$id/$value.png?size=300&keep_aspect_ratio=true"
            "url" -> value
            else -> null
        }
    }

    private fun text(json: org.json.JSONObject, field: String): String? =
        if (json.isNull(field)) null else json.optString(field).takeIf { it.isNotEmpty() }

    private fun clear() {
        known.clear()
        asking.clear()
        missedAt.clear()
    }

    private const val BATCH = 25
    private const val MAX_GAMES = 300
    private const val RETRY_MS = 10 * 60_000L
}
