package com.github.yutaplug.fixes.profileboard

import com.aliucord.Http
import com.aliucord.Logger
import com.aliucord.Utils
import org.json.JSONArray
import org.json.JSONObject

/** A value an app widget shows: text, a number (with how to show it), or an image. */
internal sealed class WidgetValue {
    class Text(val text: String) : WidgetValue()
    class Number(val number: Double) : WidgetValue()
    class Image(val url: String) : WidgetValue()
}

/** An app's widget layout: its top and bottom surfaces (`widget_top`, `widget_bottom`) and its images by key. */
internal class AppWidgetConfig(val top: JSONObject?, val bottom: JSONObject?, val assets: Map<String, String>)

/**
 * What application widgets need besides the board: each app's widget layout (`GET /applications/{id}/widget-configs`,
 * docs.discord.food: Widgets) and each person's data for their apps (`GET /users/{id}/application-identities` with
 * profiles), which the layout's fields point into. Both are looked up off the main thread, kept (bounded) and read
 * on the main thread, and cleared when the fix stops.
 *
 * The data is read the way Discord's client does: the profile's `username`, every `data.primary` field by its name,
 * and every `data.dynamic` entry by its `name` (text, number or image).
 */
internal object AppWidgets {
    private val logger = Logger("Fixes/ProfileBoard")

    /** By application id; null when the app has no usable layout. */
    private val configs = lru<Long, AppWidgetConfig?>(MAX_APPS)

    /** By user id, then application id: the data their widgets show. */
    private val people = lru<Long, Map<Long, Map<String, WidgetValue>>>(MAX_PEOPLE)

    private val asking = HashSet<String>()
    private val failedAt = HashMap<String, Long>()

    /** Told (main thread) when something new arrived. */
    var onLoaded: (() -> Unit)? = null

    fun config(appId: Long): AppWidgetConfig? = configs[appId]

    fun hasConfig(appId: Long) = configs.containsKey(appId)

    fun data(userId: Long, appId: Long): Map<String, WidgetValue>? = people[userId]?.get(appId)

    fun hasData(userId: Long) = people.containsKey(userId)

    /** Drops [userId]'s data, so it's looked up again (their profile was just loaded). Main thread. */
    fun forget(userId: Long) {
        people.remove(userId)
        failedAt.remove("user:$userId")
    }

    /** Looks up what [userId]'s app widgets for [appIds] still need. Main thread. */
    fun want(userId: Long, appIds: List<Long>) {
        if (!people.containsKey(userId)) ask("user:$userId") { loadPerson(userId) }
        for (appId in appIds) if (!configs.containsKey(appId)) ask("app:$appId") { loadConfig(appId) }
    }

    private fun ask(key: String, load: () -> Unit) {
        if (asking.contains(key)) return
        val failed = failedAt[key]
        if (failed != null && System.currentTimeMillis() - failed < RETRY_MS) return
        asking.add(key)
        Utils.threadPool.execute {
            val ok = try {
                load()
                true
            } catch (e: Throwable) {
                logger.warn("Couldn't load $key for a profile widget: ${e.message}")
                false
            }
            Utils.mainThread.post {
                asking.remove(key)
                if (!ok) {
                    if (failedAt.size >= MAX_APPS) failedAt.clear()
                    failedAt[key] = System.currentTimeMillis()
                }
            }
        }
    }

    private fun loadConfig(appId: Long) {
        val list = JSONArray(get("/applications/$appId/widget-configs"))
        // A published layout, else whatever there is.
        var chosen: JSONObject? = null
        var i = 0
        while (i < list.length()) {
            val entry = list.optJSONObject(i++) ?: continue
            if (chosen == null || entry.optString("status") == "published" && chosen.optString("status") != "published") chosen = entry
        }
        val config = chosen?.let { read(appId, it) }
        Utils.mainThread.post {
            configs[appId] = config
            onLoaded?.invoke()
        }
    }

    private fun read(appId: Long, entry: JSONObject): AppWidgetConfig {
        val surfaces = entry.optJSONObject("surfaces")
        val assets = HashMap<String, String>()
        entry.optJSONArray("resolved_assets")?.let { list ->
            var i = 0
            while (i < list.length()) {
                val asset = list.optJSONObject(i++) ?: continue
                val key = asset.optString("key").takeIf { it.isNotEmpty() } ?: continue
                val id = asset.optString("asset_id").takeIf { it.isNotEmpty() } ?: asset.optString("id").takeIf { it.isNotEmpty() } ?: continue
                assets[key] = "https://cdn.discordapp.com/app-assets/$appId/$id.png?size=512"
            }
        }
        return AppWidgetConfig(surfaces?.optJSONObject("widget_top"), surfaces?.optJSONObject("widget_bottom"), assets)
    }

    private fun loadPerson(userId: Long) {
        val json = JSONObject(get("/users/$userId/application-identities?with_profiles=true"))
        val byApp = HashMap<Long, Map<String, WidgetValue>>()
        val identities = json.optJSONArray("identities") ?: JSONArray()
        var i = 0
        while (i < identities.length()) {
            val identity = identities.optJSONObject(i++) ?: continue
            val appId = identity.optString("application_id").toLongOrNull() ?: continue
            val profile = identity.optJSONObject("profile") ?: identity.optJSONArray("profiles")?.optJSONObject(0) ?: continue
            // The first identity per app is the one shown.
            if (!byApp.containsKey(appId)) byApp[appId] = values(profile)
        }
        Utils.mainThread.post {
            people[userId] = byApp
            onLoaded?.invoke()
        }
    }

    private fun values(profile: JSONObject): Map<String, WidgetValue> {
        val values = HashMap<String, WidgetValue>()
        if (!profile.isNull("username")) profile.optString("username").takeIf { it.isNotEmpty() }?.let { values["username"] = WidgetValue.Text(it) }
        val data = profile.optJSONObject("data") ?: return values
        data.optJSONObject("primary")?.let { primary ->
            val names = primary.keys()
            while (names.hasNext()) {
                val name = names.next()
                when (val raw = primary.opt(name)) {
                    is String -> values[name] = WidgetValue.Text(raw)
                    is Number -> values[name] = WidgetValue.Number(raw.toDouble())
                    is JSONObject -> image(raw)?.let { values[name] = it }
                }
            }
        }
        data.optJSONArray("dynamic")?.let { list ->
            var i = 0
            while (i < list.length()) {
                val entry = list.optJSONObject(i++) ?: continue
                val name = entry.optString("name").takeIf { it.isNotEmpty() } ?: continue
                when (entry.optInt("type")) {
                    TEXT -> values[name] = WidgetValue.Text(entry.optString("value"))
                    NUMBER -> values[name] = WidgetValue.Number(entry.optDouble("value"))
                    IMAGE -> entry.optJSONObject("value")?.let(::image)?.let { values[name] = it }
                }
            }
        }
        return values
    }

    /** An unfurled media item with a size, as Discord's client requires; its proxied URL. */
    private fun image(media: JSONObject): WidgetValue.Image? {
        if (media.optInt("width") <= 0 || media.optInt("height") <= 0) return null
        val url = media.optString("proxy_url").takeIf { it.isNotEmpty() } ?: media.optString("url").takeIf { it.isNotEmpty() } ?: return null
        return WidgetValue.Image(url)
    }

    private fun get(route: String): String = Http.Request.newDiscordRNRequest(route, "GET").use { request ->
        request.setRequestTimeout(15_000)
        val response = request.execute()
        if (!response.ok()) throw IllegalStateException("HTTP ${response.statusCode}")
        response.text()
    }

    fun clear() {
        configs.clear()
        people.clear()
        asking.clear()
        failedAt.clear()
        onLoaded = null
    }

    private fun <K, V> lru(max: Int) = object : LinkedHashMap<K, V>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?) = size > max
    }

    // Dynamic field types (docs.discord.food: User Application Profile Dynamic Field Type).
    private const val TEXT = 1
    private const val NUMBER = 2
    private const val IMAGE = 3

    private const val MAX_APPS = 50
    private const val MAX_PEOPLE = 30
    private const val RETRY_MS = 10 * 60_000L
}
