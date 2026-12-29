package com.github.yutaplug.fixes.connectioninfo

import org.json.JSONObject

/** An account of [type] that someone linked in one of Discord's newer ways, as the profile's connections name it. */
internal class LinkedGame(val type: String, val id: String, val name: String)

/**
 * Riot Games and Battle.net accounts. Since 2026 Discord keeps them apart from the profile's connections, as identities
 * in those companies' apps (`GET /users/{id}/application-identities`). The rules here are the web client's.
 */
internal object LinkedGames {
    /** The apps whose identities are shown as connections, and the connection type each has the icon of. */
    private val TYPES = mapOf(
        "1443033465766281327" to "riotgames",
        "1356665549089800303" to "battlenet",
    )

    /** The accounts in Discord's answer that their owner shows on the profile. */
    fun read(answer: String): List<LinkedGame> {
        val identities = JSONObject(answer).optJSONArray("identities") ?: return emptyList()
        val found = ArrayList<LinkedGame>()
        var i = 0
        while (i < identities.length()) {
            val identity = identities.optJSONObject(i++) ?: continue
            val type = TYPES[identity.optString("application_id")] ?: continue
            val profile = identity.optJSONObject("profile") ?: continue
            if (!profile.optBoolean("connection_visible") || profile.isNull("username")) continue
            val name = profile.optString("username")
            if (name.isNotEmpty()) found.add(LinkedGame(type, identity.optString("provider_issued_user_id"), name))
        }
        return found
    }

    /** Whether an old connection of [type] gives way to one of [games], which is the same account. */
    fun replaces(games: List<LinkedGame>, type: String): Boolean {
        val newer = if (type == "leagueoflegends") "riotgames" else type
        for (game in games) if (game.type == newer) return true
        return false
    }
}
