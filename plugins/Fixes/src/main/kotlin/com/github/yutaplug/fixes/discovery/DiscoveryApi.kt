package com.github.yutaplug.fixes.discovery

import android.net.Uri
import com.aliucord.Http
import com.aliucord.Logger
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** A server listed in Discovery. */
internal class DiscoverableServer(
    val id: Long,
    val name: String,
    val description: String,
    val icon: String?,
    val members: Int,
    val online: Int,
)

/** A Discovery category (Gaming, Music, ...). */
internal class DiscoveryCategory(val id: Int, val name: String)

/** One page of servers, and whether more can be asked for. */
internal class DiscoveryPageResult(val servers: List<DiscoverableServer>, val more: Boolean)

/**
 * Discord's Discovery API (docs.discord.food, Discovery): the featured list and a category's servers
 * (`GET /discoverable-guilds`, paged by offset), text search (`GET /discoverable-guilds/search`) and the categories
 * (`GET /discovery/categories`). Blocking: call off the main thread.
 */
internal object DiscoveryApi {
    private val logger = Logger("Fixes/ServerDiscovery")

    /** The most each kind of request returns at once. */
    const val LIST_LIMIT = 48
    const val SEARCH_LIMIT = 24

    fun categories(): List<DiscoveryCategory> {
        val locale = Locale.getDefault().toString().replace('_', '-')
        val text = get("/discovery/categories?primary_only=true&locale=" + Uri.encode(locale))
        val array = JSONArray(text)
        val out = ArrayList<DiscoveryCategory>()
        var i = 0
        while (i < array.length()) {
            val item = array.optJSONObject(i++) ?: continue
            // The name is a plain string now; older answers gave {default, localizations}.
            val name = item.optJSONObject("name")?.optString("default") ?: item.optString("name")
            if (name.isNotEmpty()) out.add(DiscoveryCategory(item.optInt("id"), name))
        }
        return out
    }

    /** Featured servers, or a category's when [categoryId] is set. */
    fun list(categoryId: Int?, offset: Int): DiscoveryPageResult {
        var route = "/discoverable-guilds?limit=$LIST_LIMIT&offset=$offset"
        if (categoryId != null) route += "&categories=$categoryId"
        val json = JSONObject(get(route))
        val servers = servers(json.optJSONArray("guilds"))
        val total = json.optInt("total", -1)
        val more = if (total >= 0) offset + servers.size < total else servers.size >= LIST_LIMIT
        return DiscoveryPageResult(servers, more && servers.isNotEmpty())
    }

    /** Servers matching [query], within [categoryId] when it's set. */
    fun search(query: String, categoryId: Int?, offset: Int): DiscoveryPageResult {
        var route = "/discoverable-guilds/search?query=" + Uri.encode(query) + "&limit=$SEARCH_LIMIT&offset=$offset"
        if (categoryId != null) route += "&category_id=$categoryId"
        val text = get(route)
        // The answer's shape isn't documented: Discord's own list form, or the search index's (hits).
        val json = JSONObject(text)
        val array = json.optJSONArray("guilds") ?: json.optJSONArray("hits")
        val servers = servers(array)
        val total = if (json.has("total")) json.optInt("total") else json.optInt("nbHits", -1)
        val more = if (total >= 0) offset + servers.size < total else servers.size >= SEARCH_LIMIT
        // Discord stops paging a search at an offset of 2999.
        return DiscoveryPageResult(servers, more && servers.isNotEmpty() && offset + servers.size < 3000)
    }

    private fun servers(array: JSONArray?): List<DiscoverableServer> {
        array ?: return emptyList()
        val out = ArrayList<DiscoverableServer>()
        var i = 0
        while (i < array.length()) {
            val item = array.optJSONObject(i++) ?: continue
            val id = (item.optString("id").takeIf { it.isNotEmpty() } ?: item.optString("objectID")).toLongOrNull() ?: continue
            out.add(
                DiscoverableServer(
                    id,
                    item.optString("name"),
                    text(item, "description"),
                    text(item, "icon").takeIf { it.isNotEmpty() },
                    item.optInt("approximate_member_count"),
                    item.optInt("approximate_presence_count"),
                ),
            )
        }
        return out
    }

    /** A string field that may be null in the JSON. */
    private fun text(item: JSONObject, key: String): String = if (item.isNull(key)) "" else item.optString(key)

    private fun get(route: String): String =
        Http.Request.newDiscordRNRequest(route, "GET").use { request ->
            val response = request.execute()
            val body = response.text()
            if (!response.ok()) {
                logger.warn("$route: HTTP ${response.statusCode} $body")
                val reason = try {
                    JSONObject(body).optString("message")
                } catch (_: Throwable) {
                    ""
                }
                throw IllegalStateException(if (reason.isNotEmpty()) reason else "HTTP ${response.statusCode}")
            }
            body
        }
}
