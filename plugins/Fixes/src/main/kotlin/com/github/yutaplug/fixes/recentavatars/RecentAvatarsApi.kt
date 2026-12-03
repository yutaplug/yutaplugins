package com.github.yutaplug.fixes.recentavatars

import android.util.Base64
import com.aliucord.Http
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** One of the account's recent profile pictures, from `GET /users/@me/avatars`. */
internal class RecentAvatar(val id: String, val storageHash: String) {
    /** Its picture on Discord's CDN ("User Archived Avatar"). */
    fun imageUrl(userId: Long, size: Int): String =
        "https://cdn.discordapp.com/avatars/$userId/archived/$id/$storageHash.png?size=$size"
}

/** Discord's recent avatars routes (docs.discord.food, Users: List and Delete Recent Avatar). */
internal object RecentAvatarsApi {
    /** The six most recent avatars, newest first, as Discord orders them. Throws when Discord refuses. */
    fun list(): List<RecentAvatar> {
        val body = call("/users/@me/avatars", "GET")
        val array = JSONObject(body).optJSONArray("avatars") ?: return emptyList()
        val avatars = ArrayList<RecentAvatar>(array.length())
        var i = 0
        while (i < array.length()) {
            val entry = array.optJSONObject(i++) ?: continue
            val id = entry.optString("id")
            val hash = entry.optString("storage_hash")
            if (id.isNotEmpty() && hash.isNotEmpty()) avatars.add(RecentAvatar(id, hash))
        }
        return avatars
    }

    /** Removes [avatar] from the account's recent avatars. Throws when Discord refuses. */
    fun delete(avatar: RecentAvatar) {
        call("/users/@me/avatars/${avatar.id}", "DELETE")
    }

    /**
     * [avatar]'s picture as a `data:` URI, the form 126.21's profile editor keeps a newly picked avatar in, so its
     * preview and Save button work as they do for a picked file.
     */
    fun dataUri(userId: Long, avatar: RecentAvatar): String {
        val connection = URL(avatar.imageUrl(userId, 512)).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 20_000
            if (connection.responseCode / 100 != 2) error("The picture didn't load (HTTP ${connection.responseCode})")
            val bytes = ByteArrayOutputStream()
            connection.inputStream.use { it.copyTo(bytes) }
            return "data:image/png;base64," + Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP)
        } finally {
            connection.disconnect()
        }
    }

    private fun call(route: String, method: String): String {
        Http.Request.newDiscordRNRequest(route, method).use { request ->
            request.setRequestTimeout(20_000)
            val response = request.execute()
            if (response.ok()) return if (response.statusCode == 204) "{}" else response.text()
            val message = try {
                val raw = request.conn.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
                JSONObject(raw).optString("message")
            } catch (_: Throwable) {
                ""
            }
            error(if (message.isEmpty()) "Discord refused it (HTTP ${response.statusCode})" else message)
        }
    }
}
