package com.github.yutaplug.fixes.gamementions

import android.content.Context
import android.net.Uri
import com.aliucord.Http
import com.aliucord.Utils
import com.discord.utilities.icon.IconUtils
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.chatpicker.ChatInputPicker
import com.github.yutaplug.fixes.chatpicker.ChatInputPicker.Row
import org.json.JSONArray
import java.util.Locale

/**
 * Newer Discord's `@game`: type `@game` and then a game's name (`@game minec`) to pick a game and mention it
 * (`<@$id>`, which the Markdown fix draws as the game's name and icon).
 *
 * Results come from the endpoint newer Discord searches with, `GET /games/autocomplete?q=…&filter_group=default`
 * (the query trimmed, lowercased, `_` as spaces, at most 100 characters), fetched a moment after typing stops
 * and kept for the session.
 */
internal class GameMentionsFix :
    Fix(
        "GameMentions",
        "@game mentions",
        "Type @game and a game's name in the chat box to mention a game, like newer Discord.",
    ) {
    private class Game(val id: String, val name: String, val icon: String?)

    /** Search results by query, the most recently used kept: every query typed is one. */
    private val results = object : LinkedHashMap<String, List<Game>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<Game>>?) = size > 100
    }
    private val loading = HashSet<String>()
    private var pending: Runnable? = null

    private val picker = ChatInputPicker(
        "@game",
        object : ChatInputPicker.Source {
            override val description = "@game · Mention a game"

            override fun rows(query: String) = rowsFor(query)
        },
    )

    override fun start(context: Context) = picker.install(patcher)

    override fun stop(context: Context) {
        patcher.unpatchAll()
        picker.uninstall()
        pending?.let { Utils.mainThread.removeCallbacks(it) }
        pending = null
        synchronized(results) {
            results.clear()
            loading.clear()
        }
    }

    private fun normalize(query: String): String {
        val text = query.trim().toLowerCase(Locale.ROOT).replace('_', ' ')
        return if (text.length > 100) text.substring(0, 100) else text
    }

    private fun rowsFor(query: String): List<Row>? {
        val q = normalize(query)
        if (q.isEmpty()) return listOf(Row.Header("Type a game's name"))
        val games = synchronized(results) { results[q] }
        if (games == null) {
            search(q)
            return listOf(Row.Header("Searching…"))
        }
        if (games.isEmpty()) return listOf(Row.Header("No games found"))
        val rows = ArrayList<Row>(games.size + 1)
        rows.add(Row.Header("Games"))
        for (game in games) {
            rows.add(Row.Choice(game.name, null, game.icon, "<@\$${game.id}>"))
        }
        return rows
    }

    /**
     * A result's icon is `{type, value}` (web: `getGameIconURL`): `hash`, an app icon on Discord's CDN, or `url`,
     * an image elsewhere. Without one, newer Discord shows a generic game icon; here the row has none.
     */
    private fun iconUrl(id: String, icon: org.json.JSONObject?): String? {
        val value = icon?.optString("value")?.takeIf { it.isNotEmpty() } ?: return null
        return when (icon.optString("type")) {
            "hash" -> id.toLongOrNull()?.let { IconUtils.getApplicationIcon(it, value, ICON_SIZE) }
            "url" -> value.takeIf { it.startsWith("https://") }
            else -> null
        }
    }

    /** Waits until typing pauses, like newer Discord, then searches once per query. */
    private fun search(q: String) {
        pending?.let { Utils.mainThread.removeCallbacks(it) }
        val run = Runnable {
            synchronized(results) {
                if (results.containsKey(q) || !loading.add(q)) return@Runnable
            }
            Utils.threadPool.execute { fetch(q) }
        }
        pending = run
        Utils.mainThread.postDelayed(run, DEBOUNCE_MS)
    }

    private fun fetch(q: String) {
        val games = ArrayList<Game>()
        var ok = false
        try {
            val route = "/games/autocomplete?q=" + Uri.encode(q) + "&filter_group=default"
            val request = Http.Request.newDiscordRequest(route)
            try {
                request.setRequestTimeout(15_000)
                val response = request.execute()
                response.assertOk()
                val array = JSONArray(response.text())
                for (i in 0 until array.length()) {
                    val game = array.optJSONObject(i) ?: continue
                    val id = game.optString("id")
                    val name = game.optString("name")
                    if (id.isEmpty() || name.isEmpty()) continue
                    games.add(Game(id, name, iconUrl(id, game.optJSONObject("icon"))))
                }
                ok = true
            } finally {
                request.close()
            }
        } catch (error: Throwable) {
            logger.error("Could not search games for \"$q\"", error)
        }
        synchronized(results) {
            loading.remove(q)
            // A failed search is tried again on the next change.
            if (ok) results[q] = games
        }
        picker.refresh()
    }

    private companion object {
        const val ICON_SIZE = 64
        const val DEBOUNCE_MS = 200L
    }
}
