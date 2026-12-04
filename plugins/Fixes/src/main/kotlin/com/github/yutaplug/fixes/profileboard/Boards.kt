package com.github.yutaplug.fixes.profileboard

import com.aliucord.Logger
import com.aliucord.Utils
import org.json.JSONArray
import org.json.JSONObject

/** One game on a widget: its application id, and the comment and tags the person gave it. */
internal class BoardGame(val id: Long, val comment: String?, val tags: List<String>)

/** One widget of a profile's board ([type] as Discord names it, see [BoardKinds]); [appId] for an app's widget. */
internal class BoardWidget(val type: String, val games: List<BoardGame>, val appId: Long = 0L)

/**
 * The profile boards seen in profile responses (`widgets`, docs.discord.food: Widgets), by user id. Read on the
 * response's thread, kept and handed out on the main thread only. A profile without widgets is kept as an empty
 * board, so a sheet whose board was removed clears.
 */
internal object Boards {
    private val logger = Logger("Fixes/ProfileBoard")

    private val byUser = object : LinkedHashMap<Long, List<BoardWidget>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, List<BoardWidget>>?) = size > MAX_USERS
    }

    /** Told (main thread) with the user whose board just arrived. */
    var onBoard: ((Long) -> Unit)? = null

    fun of(userId: Long): List<BoardWidget>? = byUser[userId]

    /** From a profile response's text; any thread. */
    fun take(text: String) {
        val userId: Long
        val widgets: List<BoardWidget>
        try {
            val json = JSONObject(text)
            userId = json.optJSONObject("user")?.optString("id")?.toLongOrNull() ?: return
            widgets = read(json.optJSONArray("widgets"))
        } catch (e: Throwable) {
            logger.error("Couldn't read a profile's board", e)
            return
        }
        Utils.mainThread.post {
            byUser[userId] = widgets
            // Their apps' data may have changed too; it's looked up again when shown.
            AppWidgets.forget(userId)
            onBoard?.invoke(userId)
        }
    }

    private fun read(list: JSONArray?): List<BoardWidget> {
        if (list == null) return emptyList()
        val widgets = ArrayList<BoardWidget>()
        var i = 0
        while (i < list.length()) {
            val data = list.optJSONObject(i++)?.optJSONObject("data") ?: continue
            val type = data.optString("type")
            if (type == BoardKinds.APPLICATION) {
                // Drawn from the app's own widget layout and the person's data for it ([AppWidgets]).
                val appId = data.optString("application_id").toLongOrNull() ?: continue
                widgets.add(BoardWidget(type, emptyList(), appId))
                continue
            }
            if (!BoardKinds.isGameList(type)) continue
            val games = ArrayList<BoardGame>()
            val entries = data.optJSONArray("games") ?: continue
            var j = 0
            while (j < entries.length()) {
                val entry = entries.optJSONObject(j++) ?: continue
                val id = entry.optString("game_id").toLongOrNull() ?: continue
                val comment = if (entry.isNull("comment")) null else entry.optString("comment").trim().takeIf { it.isNotEmpty() }
                val tags = ArrayList<String>()
                entry.optJSONArray("tags")?.let { raw ->
                    var k = 0
                    while (k < raw.length()) raw.optString(k++).takeIf { it.isNotEmpty() }?.let(tags::add)
                }
                games.add(BoardGame(id, comment, tags))
            }
            if (games.isNotEmpty()) widgets.add(BoardWidget(type, games))
        }
        // In the order the person arranged them, as Discord shows them.
        return widgets
    }

    fun clear() {
        byUser.clear()
        onBoard = null
    }

    private const val MAX_USERS = 50
}

/** The game widget types (docs.discord.food: Game Widget Type) and tags, with their names in Discord. */
internal object BoardKinds {
    private val titles = linkedMapOf(
        "favorite_games" to "Favorite Game",
        "current_games" to "Games in Rotation",
        "played_games" to "Games I Like",
        "want_to_play_games" to "Want to Play",
    )

    /** An app's own widget (like a Steam profile), drawn from its layout. */
    const val APPLICATION = "application"

    fun isGameList(type: String) = titles.containsKey(type)

    fun title(type: String) = titles[type] ?: type

    /** Drawn as a card per game, with its comment and tags; the others are a row of games. */
    fun isDetailed(type: String) = type == "favorite_games" || type == "current_games"

    private val tagNames = mapOf(
        "noob" to "Noob",
        "learning_the_ropes" to "Learning The Ropes",
        "casual" to "Casual",
        "getting_good" to "Getting Good",
        "intermediate" to "Intermediate",
        "expert" to "Expert",
        "better_than_you" to "Better Than You",
        "obsessed" to "Obsessed",
        "love_it" to "Love It",
        "kind_of_love_it" to "Kind of Love It",
        "kind_of_hate_it" to "Kind of Hate It",
        "rage_quitting" to "Rage Quitting",
        "like_it" to "Like It",
        "frustrated" to "Frustrated",
        "too_easy" to "Too Easy",
        "looking_for_group" to "Looking For Group",
        "open_to_play" to "Open To Play",
        "looking_for_tips" to "Looking For Tips",
        "open_to_teach" to "Open To Teach",
        "looking_to_discuss" to "Looking To Discuss",
    )

    /** A tag's name; an unknown one is spelled out from its value. */
    fun tag(value: String): String = tagNames[value] ?: value.split('_').joinToString(" ") { word ->
        if (word.isEmpty()) word else word.substring(0, 1).uppercase() + word.substring(1)
    }
}
