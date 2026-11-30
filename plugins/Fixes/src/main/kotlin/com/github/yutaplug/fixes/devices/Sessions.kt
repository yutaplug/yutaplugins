package com.github.yutaplug.fixes.devices

import com.aliucord.Http
import com.aliucord.utils.SerializedName
import com.github.yutaplug.fixes.savedmessages.SavedMessages
import org.json.JSONArray
import org.json.JSONObject

/** One logged-in device: an authentication session of the account. */
internal class Session(
    val hash: String,
    val os: String?,
    val platform: String?,
    val location: String?,
    /** When it was last used, in ms; 0 if unknown. */
    val lastUsed: Long,
)

/** A request Discord wants confirmed with MFA first: its ticket and the ways it can be confirmed. */
internal class MfaNeeded(val ticket: String, val methods: Set<String>) : Exception("Confirm it's you")

/**
 * Discord's sessions API (`/auth/sessions`), the same the official apps' Devices page uses. Logging devices out needs
 * MFA: Discord answers 401 with a ticket (error 60003), which is confirmed with `/mfa/finish` (a 2FA or backup code,
 * or the password on accounts without 2FA), and the request is sent again with the token it gives.
 */
internal object Sessions {
    /** The current device's session, from READY (and AUTH_SESSION_CHANGE); null until known. */
    @Volatile var currentHash: String? = null

    /** The two gateway events' shared payload field. */
    class SessionEvent(@SerializedName("auth_session_id_hash") val hash: String? = null)

    /** Blocking. Most recently used first. */
    fun list(): List<Session> {
        val (status, json) = call("GET", "/auth/sessions", null, null)
        if (status / 100 != 2) throw IllegalStateException(json.optString("message").takeIf { it.isNotEmpty() } ?: "HTTP $status")
        val array = json.optJSONArray("user_sessions") ?: JSONArray()
        val result = ArrayList<Session>()
        var i = 0
        while (i < array.length()) {
            val item = array.optJSONObject(i++) ?: continue
            val hash = item.optString("id_hash").takeIf { it.isNotEmpty() } ?: continue
            val info = item.optJSONObject("client_info")
            result.add(
                Session(
                    hash,
                    info?.text("os"),
                    info?.text("platform"),
                    info?.text("location"),
                    SavedMessages.parseDate(item.text("approx_last_used_time")),
                ),
            )
        }
        result.sortByDescending { it.lastUsed }
        return result
    }

    /** Logs [hashes] out. Blocking; throws [MfaNeeded] when Discord asks to confirm, unless [mfaToken] is given. */
    fun logOut(hashes: Collection<String>, mfaToken: String?) {
        val body = JSONObject().put("session_id_hashes", JSONArray(hashes.toList()))
        val (status, json) = call("POST", "/auth/sessions/logout", body, mfaToken)
        if (status / 100 == 2) return
        if (status == 401 && json.optInt("code") == MFA_REQUIRED) {
            val mfa = json.optJSONObject("mfa")
            val ticket = mfa?.optString("ticket").orEmpty()
            if (ticket.isNotEmpty()) {
                val methods = HashSet<String>()
                val list = mfa?.optJSONArray("methods")
                var i = 0
                while (list != null && i < list.length()) list.optJSONObject(i++)?.optString("type")?.let { methods.add(it) }
                throw MfaNeeded(ticket, methods)
            }
        }
        throw IllegalStateException(json.optString("message").takeIf { it.isNotEmpty() } ?: "HTTP $status")
    }

    /** Confirms [ticket] with a code ([type] totp/backup) or the password; returns the token for the retry. */
    fun confirm(ticket: String, type: String, data: String): String {
        val (status, json) = call("POST", "/mfa/finish", JSONObject().put("ticket", ticket).put("mfa_type", type).put("data", data), null)
        val token = json.optString("token")
        if (status / 100 != 2 || token.isEmpty()) {
            throw IllegalStateException(json.optString("message").takeIf { it.isNotEmpty() } ?: "That didn't work, try again")
        }
        return token
    }

    private fun JSONObject.text(name: String): String? = if (isNull(name)) null else optString(name).takeIf { it.isNotEmpty() }

    private fun call(method: String, path: String, body: JSONObject?, mfaToken: String?): Pair<Int, JSONObject> {
        Http.Request.newDiscordRNRequest(path, method).use { request ->
            request.setRequestTimeout(15_000)
            if (mfaToken != null) {
                request.setHeader("X-Discord-MFA-Authorization", mfaToken)
                request.setHeader("Cookie", "__Secure-recent_mfa=$mfaToken")
            }
            if (body != null) {
                request.setHeader("Content-Type", "application/json")
                request.executeWithBody(body.toString())
            } else {
                request.execute()
            }
            val status = request.conn.responseCode
            val stream = if (status / 100 == 2) request.conn.inputStream else request.conn.errorStream
            val text = try {
                stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            } catch (_: Throwable) {
                ""
            }
            val json = try {
                if (text.trim().isEmpty()) JSONObject() else JSONObject(text)
            } catch (_: Throwable) {
                JSONObject()
            }
            return status to json
        }
    }

    private const val MFA_REQUIRED = 60003
}
