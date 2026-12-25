package com.github.yutaplug.fixes.serversettings

import com.aliucord.Http
import com.aliucord.Logger
import com.discord.stores.StoreStream
import com.github.yutaplug.fixes.CaptchaRequests
import com.github.yutaplug.fixes.OpenActivities
import com.github.yutaplug.fixes.serverlinks.ServerPages
import org.json.JSONArray
import org.json.JSONObject

/** One command of an app in a server, with the overrides it has of its own. */
internal class ServerCommand(json: JSONObject, var overrides: Map<String, CommandOverride>) {
    val id: Long = ServerPages.id(json, "id")
    val type: Int = json.optInt("type", SLASH)
    val description: String = ServerPages.text(json, "description_localized").ifEmpty { ServerPages.text(json, "description") }

    /** The permissions members need for it, 0 for administrators only, or null for none. */
    val defaults: Long? = ServerPages.text(json, "default_member_permissions").toLongOrNull()

    /** As newer Discord writes it: slash commands with their slash. */
    val title: String = ServerPages.text(json, "name_localized").ifEmpty { ServerPages.text(json, "name") }
        .let { if (type == SLASH) "/$it" else it }

    /** What kind of command it is, for those that aren't slash commands and have no description. */
    val about: String = description.ifEmpty {
        when (type) {
            USER -> "In the Apps menu of a member"
            MESSAGE -> "In the Apps menu of a message"
            ACTIVITY -> "Starts the app's activity"
            else -> "Slash command"
        }
    }

    companion object {
        const val SLASH = 1
        const val USER = 2
        const val MESSAGE = 3
        const val ACTIVITY = 4
    }
}

/** An app's commands in a server and who can use them, shared by the pages that show and change them. */
internal class AppCommands(val guildId: Long, val appId: Long, val appName: String) {
    private val logger = Logger("Fixes/ServerSettingsFix")

    /** The app's own overrides, which count for all its commands. */
    var overrides: Map<String, CommandOverride> = emptyMap()
        private set

    /** Slash commands first, then by name, like newer Discord. */
    var commands: List<ServerCommand> = emptyList()
        private set

    /** Called on the main thread after new overrides were saved. */
    var onSaved: (() -> Unit)? = null

    /** Whether you can use [command], or the app's commands without one, going by [app] and [own]. */
    fun youCanUse(app: Map<String, CommandOverride>, command: ServerCommand?, own: Map<String, CommandOverride>?): Boolean {
        val me = StoreStream.getUsers().me.id
        return CommandRules.canUse(
            guildId,
            me,
            StoreStream.getGuilds().getMember(guildId, me)?.roles ?: emptyList(),
            StoreStream.getPermissions().guildPermissions[guildId] ?: 0L,
            app,
            own,
            command?.defaults,
        )
    }

    /** Blocking; throws when Discord refuses. */
    fun load() {
        val forApp = loadAppOverrides()
        // Discord's own page gets them here, which docs.discord.food doesn't have.
        val json = JSONObject(ServerPages.get("/guilds/$guildId/application-commands/$appId") ?: "{}")
        val byCommand = HashMap<Long, Map<String, CommandOverride>>()
        for (item in ServerPages.objects(json.optJSONArray("permissions"))) {
            byCommand[ServerPages.id(item, "id")] = read(item.optJSONArray("permissions"))
        }
        val found = ArrayList<ServerCommand>()
        for (item in ServerPages.objects(json.optJSONArray("application_commands"))) {
            if (ServerPages.id(item, "application_id") != appId) continue
            // Only those that work in servers, for apps added to one.
            if (!lists(item, "integration_types") || !lists(item, "contexts")) continue
            found.add(ServerCommand(item, byCommand[ServerPages.id(item, "id")] ?: emptyMap()))
        }
        found.sortWith(compareBy({ it.type != ServerCommand.SLASH }, { it.title.lowercase() }))
        overrides = forApp
        commands = found
    }

    /** Whether the server's own kind, 0 in both lists, is in [name]'s. Without a list, it's in. */
    private fun lists(command: JSONObject, name: String): Boolean {
        val values = command.optJSONArray(name) ?: return true
        var i = 0
        while (i < values.length()) if (values.optInt(i++, -1) == 0) return true
        return false
    }

    /** Discord answers 404 when the app never had any. */
    private fun loadAppOverrides(): Map<String, CommandOverride> =
        Http.Request.newDiscordRNRequest(path(appId), "GET").use { request ->
            request.setRequestTimeout(20_000).execute().use { response ->
                when {
                    response.ok() -> read(JSONObject(response.text()).optJSONArray("permissions"))
                    response.statusCode == 404 -> emptyMap()
                    else -> throw IllegalStateException("Discord refused it (HTTP ${response.statusCode})")
                }
            }
        }

    /** Replaces the overrides of [command], or the app's without one. [done] gets an error, on the main thread. */
    fun save(command: ServerCommand?, wanted: Collection<CommandOverride>, done: (String?) -> Unit) {
        val list = JSONArray()
        for (item in if (command == null) CommandRules.toSaveForApp(guildId, wanted) else wanted) {
            list.put(JSONObject().put("id", item.id.toString()).put("type", item.type).put("permission", item.allowed))
        }
        val body = JSONObject().put("permissions", list)
        CaptchaRequests.send({ OpenActivities.front() }, logger, path(command?.id ?: appId), "PUT", body) { response, error ->
            if (error != null) {
                done(error)
                return@send
            }
            val now = try {
                read(JSONObject(response ?: "").optJSONArray("permissions"))
            } catch (e: Throwable) {
                logger.warn("Couldn't read the saved command permissions", e)
                wanted.associateBy { it.key }
            }
            if (command == null) overrides = now else command.overrides = now
            onSaved?.invoke()
            done(null)
        }
    }

    /** An app's own overrides are kept under its own id, in a command's place. */
    private fun path(commandId: Long) = "/applications/$appId/guilds/$guildId/commands/$commandId/permissions"

    private fun read(list: JSONArray?): Map<String, CommandOverride> {
        val found = LinkedHashMap<String, CommandOverride>()
        for (item in ServerPages.objects(list)) {
            val override = CommandOverride(ServerPages.id(item, "id"), item.optInt("type"), item.optBoolean("permission"))
            found[override.key] = override
        }
        return found
    }
}
