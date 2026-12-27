package com.github.yutaplug.fixes.addfriend

import android.app.Activity
import com.aliucord.Http
import com.aliucord.Logger
import com.aliucord.Utils
import com.discord.utilities.time.TimeUtils
import com.github.yutaplug.fixes.CaptchaRequests
import org.json.JSONArray
import org.json.JSONObject

/**
 * The link that adds you as a friend: an invite of your account instead of a server (`/users/@me/invites`). They run
 * out after some days or uses, so one that still works is used again, and a new one is only made without any.
 */
internal object FriendLink {
    private const val PATH = "/users/@me/invites"

    /** Discord's invite type for friends (servers are 0, group DMs 1). */
    private const val FRIEND = 2

    /** Finds or makes your link. [done] runs on the main thread, with the link or with an error message. */
    fun get(activity: () -> Activity?, logger: Logger, done: (link: String?, error: String?) -> Unit) {
        Utils.threadPool.execute {
            val code = try {
                usable(existing(), System.currentTimeMillis()) { TimeUtils.parseUTCDate(it) }
            } catch (e: Throwable) {
                logger.error("Couldn't load your friend links", e)
                Utils.mainThread.post { done(null, "Couldn't load your friend link. Try again later.") }
                return@execute
            }
            if (code != null) {
                Utils.mainThread.post { done(linkOf(code), null) }
                return@execute
            }
            CaptchaRequests.send(activity, logger, PATH, "POST", JSONObject()) { response, error ->
                val made = try {
                    response?.let { JSONObject(it).optString("code") }?.takeIf { it.isNotEmpty() }
                } catch (e: Exception) {
                    logger.error("Couldn't read the new friend link", e)
                    null
                }
                if (made != null) done(linkOf(made), null) else done(null, error ?: "Couldn't make a friend link.")
            }
        }
    }

    private fun linkOf(code: String) = "https://discord.gg/$code"

    private fun existing(): JSONArray = Http.Request.newDiscordRNRequest(PATH, "GET").use { request ->
        request.setRequestTimeout(20_000).execute().use { response ->
            if (!response.ok()) throw IllegalStateException("HTTP ${response.statusCode}")
            JSONArray(response.text())
        }
    }

    /** The code of the friend invite in [invites] that works the longest from [now] on, or null when none does. */
    fun usable(invites: JSONArray, now: Long, timeOf: (String) -> Long): String? {
        var best: String? = null
        var bestEnd = now
        var place = 0
        while (place < invites.length()) {
            val invite = invites.optJSONObject(place++) ?: continue
            val code = invite.optString("code")
            if (code.isEmpty() || invite.optInt("type", FRIEND) != FRIEND) continue
            val mostUses = invite.optInt("max_uses")
            if (mostUses > 0 && invite.optInt("uses") >= mostUses) continue
            val end = if (invite.isNull("expires_at")) Long.MAX_VALUE else timeOf(invite.getString("expires_at"))
            if (end > bestEnd) {
                best = code
                bestEnd = end
            }
        }
        return best
    }
}
