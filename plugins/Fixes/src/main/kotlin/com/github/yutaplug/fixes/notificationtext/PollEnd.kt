package com.github.yutaplug.fixes.notificationtext

import android.os.Looper
import com.aliucord.Http
import com.aliucord.Logger
import com.discord.stores.StoreStream
import com.discord.utilities.fcm.NotificationData
import org.json.JSONArray
import org.json.JSONObject

/**
 * What the push for an ended poll leaves out. Discord posts that message itself, in the name of whoever made the poll,
 * and its push has their account's name and avatar, where other messages' pushes have those of the server. It may have
 * the poll's question without its result too.
 *
 * Both are asked for when they're needed, on the thread Discord handles the push on (never the main one), so the
 * notification waits for them, but not long. After a request that failed, it's shown with what there is.
 */
internal class PollEnd(private val data: NotificationData, private val logger: Logger) {
    class Profile(val nick: String?, val avatar: String?)

    private var canAsk = Looper.myLooper() != Looper.getMainLooper()

    /** The author's profile in the poll's server, or null when it's not in one or can't be found out. */
    fun profile(): Profile? {
        val guildId = data.guildId
        if (guildId <= 0L || data.userId <= 0L) return null
        StoreStream.getGuilds().getMember(guildId, data.userId)?.let { return Profile(it.nick, it.avatarHash) }
        val member = JSONObject(ask("/guilds/$guildId/members/${data.userId}") ?: return null)
        return Profile(textOf(member, "nick"), textOf(member, "avatar"))
    }

    /** The message's embed with the poll's result. */
    fun result(): JSONObject? {
        // Users can't ask for a single message.
        val answer = ask("/channels/${data.channelId}/messages?around=${data.messageId}&limit=2") ?: return null
        val messages = JSONArray(answer)
        val id = data.messageId.toString()
        var i = 0
        while (i < messages.length()) {
            val message = messages.optJSONObject(i++) ?: continue
            if (message.optString("id") == id) return message.optJSONArray("embeds")?.optJSONObject(0)
        }
        return null
    }

    private fun ask(route: String): String? {
        if (!canAsk) return null
        try {
            Http.Request.newDiscordRNRequest(route, "GET").use { request ->
                request.setRequestTimeout(TIMEOUT_MS)
                val response = request.execute()
                if (response.ok()) return response.text()
                logger.warn("An ended poll's notification: HTTP ${response.statusCode}")
            }
        } catch (e: Exception) {
            // No connection, so the other request would only make the notification later.
            canAsk = false
            logger.warn("An ended poll's notification: $e")
        }
        return null
    }

    private fun textOf(json: JSONObject, key: String): String? =
        if (json.isNull(key)) null else json.optString(key).takeIf { it.trim().isNotEmpty() }

    private companion object {
        const val TIMEOUT_MS = 3_000
    }
}
