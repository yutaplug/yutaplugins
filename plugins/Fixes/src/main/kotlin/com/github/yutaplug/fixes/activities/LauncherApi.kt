package com.github.yutaplug.fixes.activities

import android.net.Uri
import android.os.SystemClock
import com.aliucord.Http
import com.aliucord.Logger
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** An app as the app directory lists it. */
internal class DirectoryApp(
    val id: Long,
    val name: String,
    val icon: String?,
    val description: String,
    /** The app's flags; [isActivity] for those that run as activities. */
    val flags: Long,
    /**
     * The wide pictures for a Promoted card, best first: the first one that loads is shown, since some are gone from
     * Discord's CDN (Magic Garden's cover image is). An activity's own cover ([LauncherApi.activityCover]) goes before.
     */
    val bannerUrls: List<String>,
    /** A picture to show instead of the app's icon (its bot's avatar). */
    private val pictureUrl: String? = null,
) {
    val iconUrl: String?
        get() = pictureUrl ?: icon?.let { "https://cdn.discordapp.com/app-icons/$id/$it.png?size=128" }

    val isActivity: Boolean get() = flags and EMBEDDED != 0L

    fun asActivity() = ActivityApp(id, name, icon, description)

    private companion object {
        /** EMBEDDED in docs.discord.food's application flags. */
        const val EMBEDDED = 1L shl 17
    }
}

/** A section of the app launcher: [promoted] ones are cards in two columns, the others rows. */
internal class DirectorySection(val title: String, val promoted: Boolean, val apps: List<DirectoryApp>)

/**
 * The app directory the app launcher shows (docs.discord.food: Application Directory): its sections
 * (`/application-directory-static/collections`, kept for a while) and its search. Blocking: call off the main thread.
 */
internal object LauncherApi {
    private val logger = Logger("Fixes/Activities")

    private class Kept(val at: Long, val sections: List<DirectorySection>)

    /** The sections, by surface. */
    private val kept = HashMap<Int, Kept>()

    /**
     * The launcher's sections: Promoted first, then the categories, in Discord's order. Always the in-text launcher's
     * (surface 2): the voice one (3) has no collections, which left the launcher empty in calls. Calls show only its
     * activities, which is all it lists now anyway.
     */
    fun sections(): List<DirectorySection> {
        val surface = SURFACE_CHAT
        synchronized(kept) {
            kept[surface]?.let { if (SystemClock.elapsedRealtime() - it.at < KEEP_MS) return it.sections }
        }
        val array = JSONArray(get("/application-directory-static/collections?surface=$surface&platform=$ANDROID&locale=${locale()}"))
        val found = ArrayList<Pair<Int, DirectorySection>>()
        var i = 0
        while (i < array.length()) {
            val collection = array.optJSONObject(i++) ?: continue
            // Only what Discord offers on Android phones.
            if (collection.optInt("platforms", ANDROID) and ANDROID == 0) continue
            val items = sortedByPosition(collection.optJSONArray("application_directory_collection_items"))
            val apps = ArrayList<DirectoryApp>()
            for (item in items) appOf(item.optJSONObject("application"), item)?.let { apps.add(it) }
            if (apps.isEmpty()) continue
            val promoted = collection.optInt("type") == PROMOTED
            val title = collection.optString("title").ifEmpty { if (promoted) "Promoted" else "Apps" }
            // Promoted on top, like newer Discord.
            val order = if (promoted) Int.MIN_VALUE else collection.optInt("position")
            found.add(order to DirectorySection(title, promoted, apps))
        }
        found.sortWith(Comparator { a, b -> a.first.compareTo(b.first) })
        val sections = found.map { it.second }
        synchronized(kept) { kept[surface] = Kept(SystemClock.elapsedRealtime(), sections) }
        return sections
    }

    /** Apps in the directory matching [query]. */
    fun search(query: String, guildId: Long?): List<DirectoryApp> {
        var route = "/application-directory-static/search?query=${Uri.encode(query.take(100))}&page_size=$SEARCH_SIZE&locale=${locale()}"
        if (guildId != null) route += "&guild_id=$guildId"
        val results = JSONObject(get(route)).optJSONArray("results") ?: return emptyList()
        val out = ArrayList<DirectoryApp>()
        var i = 0
        while (i < results.length()) {
            val result = results.optJSONObject(i++) ?: continue
            if (result.optInt("type") != RESULT_APP) continue
            appOf(result.optJSONObject("data"), null)?.let { out.add(it) }
        }
        return out
    }

    fun clear() {
        synchronized(kept) { kept.clear() }
        synchronized(covers) { covers.clear() }
    }

    /** An app from the directory's JSON; [item] is its collection entry, which may have its own banner picture. */
    private fun appOf(app: JSONObject?, item: JSONObject?): DirectoryApp? {
        if (app == null) return null
        val id = app.optString("id").toLongOrNull() ?: return null
        val banners = ArrayList<String>(3)
        item?.let { entry -> text(entry, "image_hash")?.let { banners.add("$CDN/application-directory/collection-items/${entry.optString("id")}/$it.png?size=512") } }
        text(app, "cover_image")?.let { banners.add("$CDN/app-icons/$id/$it.png?size=512") }
        app.optJSONObject("bot")?.let { bot -> text(bot, "banner")?.let { banners.add("$CDN/banners/${bot.optString("id")}/$it.png?size=512") } }
        val flags = app.optString("flags_new").toLongOrNull() ?: app.optLong("flags")
        return DirectoryApp(id, app.optString("name", "App"), text(app, "icon"), app.optString("description"), flags, banners)
    }

    /** Activities' own cover pictures (null: none), by app id; bounded, the oldest forgotten. */
    private val covers = object : LinkedHashMap<Long, String?>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, String?>) = size > MAX_COVERS
    }

    /** The activity's cover if it's known already: null when it isn't (then [activityCover]), "" when it has none. */
    fun knownCover(id: Long): String? = synchronized(covers) { if (covers.containsKey(id)) covers[id] ?: "" else null }

    /**
     * The picture newer Discord shows on an activity's card: its `embedded_cover` asset (`/oauth2/applications/{id}/assets`).
     * Blocking, once per app; null when it has none or Discord can't be reached.
     */
    fun activityCover(id: Long): String? {
        knownCover(id)?.let { return it.ifEmpty { null } }
        val url = try {
            val assets = JSONArray(get("/oauth2/applications/$id/assets"))
            var found: String? = null
            var i = 0
            while (found == null && i < assets.length()) {
                val asset = assets.optJSONObject(i++) ?: continue
                if (asset.optString("name") == "embedded_cover") found = "$CDN/app-assets/$id/${asset.optString("id")}.png?size=512"
            }
            found
        } catch (e: Throwable) {
            // Not remembered, so it's tried again next time.
            return null
        }
        synchronized(covers) { covers[id] = url }
        return url
    }

    private fun sortedByPosition(array: JSONArray?): List<JSONObject> {
        val out = ArrayList<JSONObject>()
        if (array == null) return out
        var i = 0
        while (i < array.length()) array.optJSONObject(i++)?.let { out.add(it) }
        out.sortWith(Comparator { a, b -> a.optInt("position").compareTo(b.optInt("position")) })
        return out
    }

    private fun text(json: JSONObject, key: String): String? =
        if (json.isNull(key)) null else json.optString(key).takeIf { it.isNotEmpty() }

    private fun locale(): String = Locale.getDefault().toLanguageTag()

    private fun get(route: String): String {
        Http.Request.newDiscordRNRequest(route, "GET").use { request ->
            request.setRequestTimeout(20_000)
            val response = request.execute()
            if (response.ok()) return response.text()
            logger.warn("GET $route: HTTP ${response.statusCode}")
            throw IllegalStateException("Discord answered ${response.statusCode}")
        }
    }

    private const val CDN = "https://cdn.discordapp.com"
    private const val SURFACE_CHAT = 2
    private const val ANDROID = 1 shl 1
    private const val PROMOTED = 5
    private const val RESULT_APP = 1
    private const val SEARCH_SIZE = 20
    private const val KEEP_MS = 30 * 60_000L
    private const val MAX_COVERS = 100
}
