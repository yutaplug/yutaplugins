package com.github.yutaplug.fixes.modernprofile

import com.aliucord.Http
import com.aliucord.Logger
import com.aliucord.patcher.PreHook
import com.discord.stores.StoreStream
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.ProfileResponses
import org.json.JSONObject
import java.util.Collections
import java.util.regex.Pattern

/**
 * Who of your friends is friends with someone, from their profile. Aliucord asks for profiles without the mutual friends
 * and servers, so its request is changed to have them: that needs no request of its own, which Discord limits. Discord's
 * `UserProfile` has the servers, but no friends, which are read from the response.
 */
internal object MutualFriends {
    private val logger = Logger("Fixes/ModernProfile")

    /** The route of Aliucord's profile request, up to what's changed. */
    private val PROFILE = Pattern.compile("^/users/(\\d+)/profile\\?with_mutual_guilds=(?:true|false)")

    /** The ids of the friends in common, by user. The last profiles opened. */
    private val friends: MutableMap<Long, LongArray> = Collections.synchronizedMap(
        object : LinkedHashMap<Long, LongArray>(32, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, LongArray>?) = size > 100
        },
    )

    private val onProfile = ProfileResponses.Listener { _, text -> read(text) }

    fun start(fix: Fix) {
        ProfileResponses.listen(fix.patcher.api, onProfile)
        // Runs once per request made through Aliucord.
        fix.patcher.patch(
            Http.Request::class.java.getDeclaredMethod("newDiscordRNRequest", String::class.java, String::class.java),
            PreHook { call ->
                val route = call.args[0] as? String ?: return@PreHook
                if (!route.startsWith("/users/")) return@PreHook
                val found = PROFILE.matcher(route)
                if (!found.find() || found.group(1) == StoreStream.getUsers().me?.id?.toString()) return@PreHook
                call.args[0] = "/users/${found.group(1)}/profile?with_mutual_guilds=true&with_mutual_friends=true" +
                    route.substring(found.end())
            },
        )
    }

    fun stop() {
        ProfileResponses.forget(onProfile)
        friends.clear()
    }

    /** Null while they aren't known. */
    fun of(userId: Long): LongArray? = friends[userId]

    private fun read(text: String) {
        if (!text.contains("\"mutual_")) return
        try {
            val profile = JSONObject(text)
            val userId = profile.optJSONObject("user")?.optString("id")?.toLongOrNull() ?: return
            val list = profile.optJSONArray("mutual_friends")
            // Left out for bots and people who blocked you.
            if (list == null && !profile.has("mutual_guilds")) return
            val ids = ArrayList<Long>()
            var i = 0
            while (list != null && i < list.length()) {
                list.optJSONObject(i++)?.optString("id")?.toLongOrNull()?.let { ids.add(it) }
            }
            friends[userId] = ids.toLongArray()
        } catch (e: Exception) {
            logger.error("Couldn't read a profile's mutual friends", e)
        }
    }
}
