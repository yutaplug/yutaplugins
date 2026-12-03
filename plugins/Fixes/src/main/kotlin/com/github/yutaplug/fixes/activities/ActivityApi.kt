package com.github.yutaplug.fixes.activities

import android.net.Uri
import com.aliucord.Http
import com.aliucord.Logger
import com.discord.stores.StoreApplicationInteractions
import com.discord.stores.StoreStream
import org.json.JSONArray
import org.json.JSONObject

/** An activity that can be started: its app's id, name, icon and short description. */
internal class ActivityApp(val id: Long, val name: String, val icon: String?, val description: String) {
    val iconUrl: String?
        get() = icon?.let { "https://cdn.discordapp.com/app-icons/$id/$it.png?size=128" }
}

/**
 * The API calls activities need (docs.discord.food: Applications, Embedded Activities; OAuth2). Blocking: call off the
 * main thread. A refused call throws with Discord's own message.
 */
internal object ActivityApi {
    private val logger = Logger("Fixes/Activities")

    /** The activities that can be started (in [guildId]'s channels, or in DMs without one): `GET /activities/shelf`. */
    fun shelf(guildId: Long?): List<ActivityApp> {
        val json = JSONObject(call("/activities/shelf" + if (guildId != null) "?guild_id=$guildId" else "", "GET", null))
        val apps = HashMap<Long, JSONObject>()
        json.optJSONArray("applications")?.let { array ->
            var i = 0
            while (i < array.length()) {
                val app = array.optJSONObject(i++) ?: continue
                apps[app.optString("id").toLongOrNull() ?: continue] = app
            }
        }
        val out = ArrayList<ActivityApp>()
        val configs = json.optJSONArray("activities") ?: JSONArray()
        var i = 0
        while (i < configs.length()) {
            val config = configs.optJSONObject(i++) ?: continue
            val id = config.optString("application_id").toLongOrNull() ?: continue
            val app = apps[id] ?: continue
            // Only those newer Discord offers on phones.
            val platforms = config.optJSONArray("supported_platforms")
            if (platforms != null && !contains(platforms, "android")) continue
            out.add(app(app) ?: continue)
        }
        return out
    }

    /** An app's name and icon, for an activity someone else started. */
    fun app(applicationId: Long): ActivityApp? = try {
        app(JSONObject(call("/applications/$applicationId/rpc", "GET", null)))
    } catch (e: Throwable) {
        logger.warn("Couldn't load app $applicationId: ${e.message}")
        null
    }

    private fun app(json: JSONObject): ActivityApp? {
        val id = json.optString("id").toLongOrNull() ?: return null
        val icon = json.optString("icon").takeIf { it.isNotEmpty() && it != "null" }
        return ActivityApp(id, json.optString("name", "Activity"), icon, json.optString("description"))
    }

    /**
     * Starts [applicationId] in [channelId], or joins its instance there if one is running
     * (`POST /activities/{channel.id}/{application.id}`, answered with 204 only).
     */
    fun launch(channelId: Long, applicationId: Long) {
        call("/activities/$channelId/$applicationId", "POST", JSONObject().put("session_id", sessionId()))
    }

    /** `POST /applications/{application.id}/activities/{location.id}/instances/{instance_id}/leave`. */
    fun leave(instance: ActivityInstance) {
        val route = "/applications/${instance.applicationId}/activities/${instance.locationId}/instances/" +
            "${instance.instanceId}/leave"
        call(route, "POST", JSONObject().put("session_id", sessionId()))
    }

    /**
     * Runs an app's Entry Point command (`POST /interactions`, an APPLICATION_COMMAND whose command is type 4), which
     * is how an activity is started in a text channel or DM: Discord (or the app) answers by launching it there.
     * Returns the interaction's nonce, which an INTERACTION_FAILURE for it names.
     */
    fun runEntryPoint(applicationId: Long, command: JSONObject, channelId: Long, guildId: Long?, nonce: String): String {
        val data = JSONObject()
            .put("version", command.optString("version"))
            .put("id", command.optString("id"))
            // The command's real name: the index gives it in your language as `name`.
            .put("name", command.optString("name_default").ifEmpty { command.optString("name") })
            .put("type", ENTRY_POINT)
            .put("options", JSONArray())
            .put("attachments", JSONArray())
        val body = JSONObject()
            .put("type", APPLICATION_COMMAND)
            .put("application_id", applicationId.toString())
            .put("channel_id", channelId.toString())
            .put("data", data)
            .put("nonce", nonce)
        if (guildId != null) body.put("guild_id", guildId.toString())
        sessionId()?.let { body.put("session_id", it) }
        call("/interactions", "POST", body)
        return nonce
    }

    /** Adds the app to your account (a user install with its commands), so its Entry Point can be used anywhere. */
    fun addToAccount(applicationId: Long) {
        val query = "client_id=$applicationId&scope=applications.commands"
        call("/oauth2/authorize?$query", "POST", JSONObject().put("authorize", true).put("integration_type", USER_INSTALL).put("permissions", "0"))
    }

    /** A snowflake for now, as Discord's own nonces are. */
    fun newNonce(): String =
        (((System.currentTimeMillis() - DISCORD_EPOCH) shl 22) or (Math.random() * (1 shl 22)).toLong()).toString()

    const val ENTRY_POINT = 4
    private const val APPLICATION_COMMAND = 2
    private const val USER_INSTALL = 1
    private const val DISCORD_EPOCH = 1420070400000L

    /** What an OAuth2 authorization of [query] would grant, and whether the app already has it. */
    fun authorizeInfo(query: String): JSONObject = JSONObject(call("/oauth2/authorize?$query", "GET", null))

    /** Authorizes the app (`POST /oauth2/authorize`) and returns the code from the address Discord answers with. */
    fun authorize(query: String): String {
        // To your account, as newer Discord authorizes activities: a server install (the default) of an app asking for
        // applications.commands is refused with "Please select a server" (OAUTH2_GUILD_REQUIRED).
        val body = JSONObject().put("authorize", true).put("permissions", "0").put("integration_type", USER_INSTALL)
        val answer = JSONObject(call("/oauth2/authorize?$query", "POST", body))
        val address = answer.optString("location").ifEmpty { answer.optString("url") }
        return Uri.parse(address).getQueryParameter("code") ?: run {
            logger.warn("No code in Discord's answer to the authorization: $answer")
            throw IllegalStateException("Discord gave no code")
        }
    }

    /** The app, user and scopes an activity's access token belongs to (`GET /oauth2/@me`, with that token). */
    fun tokenInfo(accessToken: String): JSONObject {
        Http.Request("https://discord.com/api/v10/oauth2/@me", "GET").use { request ->
            request.setHeader("Authorization", "Bearer $accessToken")
            val response = request.execute()
            if (response.ok()) return JSONObject(response.text())
            throw IllegalStateException(errorOf(request, response.statusCode, "GET /oauth2/@me"))
        }
    }

    /** This app's gateway session, which Discord names in an activity's participants. */
    fun sessionId(): String? = try {
        StoreApplicationInteractions.`access$getSessionId$p`(StoreStream.getInteractions())
    } catch (_: Throwable) {
        null
    }

    private fun call(route: String, method: String, body: JSONObject?): String {
        Http.Request.newDiscordRNRequest(route, method).use { request ->
            request.setRequestTimeout(20_000)
            val response = if (body == null) {
                request.execute()
            } else {
                request.setHeader("Content-Type", "application/json")
                request.executeWithBody(body.toString())
            }
            if (response.ok()) return if (response.statusCode == 204) "{}" else response.text()
            throw IllegalStateException(errorOf(request, response.statusCode, "$method $route"))
        }
    }

    /** Discord's message for a refused request (Http's text() only reads successful ones), logged with its body. */
    private fun errorOf(request: Http.Request, status: Int, what: String): String {
        val raw = try {
            request.conn.errorStream?.bufferedReader()?.use { it.readText() }
        } catch (_: Throwable) {
            null
        }
        logger.warn("$what: HTTP $status $raw")
        val message = try {
            JSONObject(raw ?: "").optString("message")
        } catch (_: Throwable) {
            ""
        }
        return message.ifEmpty { "Discord refused it (HTTP $status)" }
    }

    private fun contains(array: JSONArray, value: String): Boolean {
        var i = 0
        while (i < array.length()) if (array.optString(i++) == value) return true
        return false
    }
}
