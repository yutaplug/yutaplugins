package com.github.yutaplug.fixes.searchfilters

import com.aliucord.Http
import com.aliucord.utils.GsonUtils
import com.aliucord.utils.GsonUtils.fromJson
import com.discord.models.domain.ModelSearchResponse
import com.discord.stores.StoreSearch
import com.discord.utilities.search.network.SearchQuery
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Sends a search that has parameters 126.21's own request has no place for. The answer is Discord's own model, so its
 * results, errors and "still indexing" screens work as before.
 */
internal object FilterSearch {
    /** The order, kept among the query's parameters until the page that's asked for is known. Never sent itself. */
    const val ORDER = "fixes_order"

    /** Parameters Discord's own request sends. Searches with only these are left to it. */
    private val known = setOf("author_id", "mentions", "channel_id", "has", "content")

    private const val PAGE = 25
    private const val STILL_INDEXING = 111000

    fun needed(query: SearchQuery): Boolean = query.params.keys.any { it !in known }

    /** A page of results: after [last], the last message already shown ([shown] of them), or the first one. Blocks. */
    fun fetch(
        target: StoreSearch.SearchTarget,
        query: SearchQuery,
        last: Long?,
        shown: Int,
        attempts: Int?,
    ): ModelSearchResponse {
        val inServer = target.type == StoreSearch.SearchTarget.Type.GUILD
        val route = StringBuilder(if (inServer) "/guilds/" else "/channels/").append(target.id)
            .append("/messages/search?include_nsfw=").append(query.includeNsfw)
        if (attempts != null) route.append("&attempts=").append(attempts)

        var minId = query.params[ExtraParams.MIN_ID]?.firstOrNull()?.toLongOrNull()
        var maxId = query.params[ExtraParams.MAX_ID]?.firstOrNull()?.toLongOrNull()
        when (query.params[ORDER]?.firstOrNull()) {
            SearchOrder.OLDEST.name -> {
                route.append("&sort_by=timestamp&sort_order=asc")
                // Discord only ever loads older messages; here the next page has newer ones.
                if (last != null) minId = Math.max(minId ?: 0L, last)
            }
            SearchOrder.RELEVANT.name -> {
                route.append("&sort_by=relevance")
                // These aren't in order of time, so pages are counted. A page can come back a little short.
                if (last != null) route.append("&offset=").append((shown + PAGE - 1) / PAGE * PAGE)
            }
            else -> if (last != null) maxId = Math.min(maxId ?: Long.MAX_VALUE, last)
        }
        if (minId != null) route.append("&min_id=").append(minId)
        if (maxId != null) route.append("&max_id=").append(maxId)

        for ((name, values) in query.params) {
            if (name == ExtraParams.MIN_ID || name == ExtraParams.MAX_ID || name == ORDER) continue
            for (value in values) route.append('&').append(name).append('=').append(URLEncoder.encode(value, "UTF-8"))
        }
        return Http.Request.newDiscordRNRequest(route.toString(), "GET").use { request ->
            request.setRequestTimeout(20_000)
            val response = request.execute()
            val body = response.text()
            if (response.statusCode == 202) {
                indexing(body)
            } else {
                GsonUtils.gsonRestApi.fromJson(body, ModelSearchResponse::class.java)
            }
        }
    }

    /** Discord has to index the server first. With this code its own search shows that and asks again by itself. */
    private fun indexing(body: String): ModelSearchResponse {
        val json = JSONObject(body)
        val wait = Math.max(Math.ceil(json.optDouble("retry_after", 2.0)).toInt(), 1)
        val indexed = json.optInt("documents_indexed", 0)
        return ModelSearchResponse(0, null, null, null, null, json.optString("message"), STILL_INDEXING, indexed, wait)
    }
}
