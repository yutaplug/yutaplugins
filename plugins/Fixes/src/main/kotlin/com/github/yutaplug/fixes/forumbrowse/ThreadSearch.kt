package com.github.yutaplug.fixes.forumbrowse

import com.aliucord.Http
import com.aliucord.utils.GsonUtils
import com.aliucord.utils.GsonUtils.fromJson
import com.discord.api.channel.Channel
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Discord's forum post search, `GET /channels/{id}/threads/search`: by title, by tags (any or all of them), active
 * and archived posts alike, newest activity or newest post first. Runs on a background thread.
 */
internal object ThreadSearch {
    const val PAGE = 25

    class Page(val posts: List<Channel>, val hasMore: Boolean)

    fun fetch(forumId: Long, filter: ForumFilter.Snapshot, offset: Int): Page {
        val route = StringBuilder("/channels/").append(forumId).append("/threads/search?sort_by=")
            .append(if (filter.byCreation) "creation_time" else "last_message_time")
            .append("&sort_order=desc&limit=").append(PAGE)
            .append("&offset=").append(offset)
        val name = filter.query.trim()
        if (name.isNotEmpty()) route.append("&name=").append(URLEncoder.encode(name.take(100), "UTF-8"))
        if (filter.tags.isNotEmpty()) {
            for (tag in filter.tags) route.append("&tag=").append(tag)
            route.append("&tag_setting=").append(if (filter.matchAll) "match_all" else "match_some")
        }
        var tries = 0
        while (true) {
            val body = get(route.toString())
            if (body.has("threads")) return read(body)
            // 202: the forum isn't indexed yet, Discord says when to ask again.
            if (++tries > 3) throw IllegalStateException("Discord is still preparing this forum's search, try again in a moment")
            val wait = body.optDouble("retry_after", 1.0)
            Thread.sleep((Math.min(Math.max(wait, 0.5), 5.0) * 1000).toLong())
        }
    }

    private fun get(route: String): JSONObject {
        Http.Request.newDiscordRNRequest(route, "GET").use { request ->
            request.setRequestTimeout(20_000)
            val response = request.execute()
            if (response.ok()) return JSONObject(response.text())
            val raw = try {
                request.conn.errorStream?.bufferedReader()?.use { it.readText() }
            } catch (_: Throwable) {
                null
            }
            val message = try {
                JSONObject(raw ?: "").optString("message")
            } catch (_: Throwable) {
                ""
            }
            throw IllegalStateException(if (message.isEmpty()) "Discord refused the search (HTTP ${response.statusCode})" else message)
        }
    }

    private fun read(body: JSONObject): Page {
        val list = body.optJSONArray("threads")
        val posts = ArrayList<Channel>()
        if (list != null) {
            var i = 0
            while (i < list.length()) {
                val json = list.optJSONObject(i++) ?: continue
                try {
                    posts.add(GsonUtils.gsonRestApi.fromJson(json.toString(), Channel::class.java))
                } catch (_: Throwable) {
                }
            }
        }
        return Page(posts, body.optBoolean("has_more", false))
    }
}
