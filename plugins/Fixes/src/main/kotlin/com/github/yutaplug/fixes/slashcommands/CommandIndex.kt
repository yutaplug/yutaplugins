package com.github.yutaplug.fixes.slashcommands

import android.os.SystemClock
import com.aliucord.Http
import com.aliucord.Logger
import com.aliucord.utils.IOUtils
import com.discord.stores.StoreStream
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Where slash commands can be used, and which ones: the command index of a server, of a DM or group DM, and the
 * apps installed to the account (`GET /{guilds,channels}/{id}/application-command-index`,
 * `/users/@me/application-command-index`), filtered like Discord's web app does for the channel at hand.
 */
internal object CommandIndex {
    /** One app with the commands of it that can be used here, ordered by name. */
    class App(val json: JSONObject, val commands: List<JSONObject>) {
        val id: String = json.optString("id")
        val name: String = json.optString("name")

        /** Its bot's user id: the index names it in `bot_id` (or a `bot` object), and it isn't always the app's id. */
        val botId: Long = json.optString("bot_id").toLongOrNull()
            ?: json.optJSONObject("bot")?.optString("id")?.toLongOrNull()
            ?: id.toLongOrNull() ?: 0L
    }

    /** Where commands are wanted: a server channel, or a DM / group DM. */
    sealed class Place {
        class Server(val guildId: Long, val channelId: Long) : Place()

        /**
         * [botId] is the other person in a 1:1 DM when that's a bot (its own commands are usable there). [hasIndex]:
         * whether the channel has its own command index, which only a bot's DM and a group DM have (the apps added
         * to it); a DM with a person has none.
         */
        class Private(val channelId: Long, val botId: Long, val hasIndex: Boolean) : Place()
    }

    private class Cached(val at: Long, val json: JSONObject?)

    /** What loading an index gave: the index (null when there's none), and whether it's current. */
    private class Got(val json: JSONObject?, val current: Boolean)

    /** The apps found, and whether every index behind them was current (false: an old copy, or none, was used). */
    class Loaded(val apps: List<App>, val complete: Boolean)

    private val cache = ConcurrentHashMap<String, Cached>()

    /** One lock per index, so it's downloaded once at a time. */
    private val locks = ConcurrentHashMap<String, Any>()

    /** When Discord allows asking for an index again after rate limiting it (elapsedRealtime). */
    private val limitedUntil = ConcurrentHashMap<String, Long>()

    private val logger = Logger("Fixes/SlashCommands")

    /** Where the last copy of each index is kept, so commands show right after starting even when loading fails. */
    @Volatile private var saved: File? = null

    fun start(folder: File) {
        saved = folder
    }

    fun clear() {
        cache.clear()
        limitedUntil.clear()
    }

    /**
     * The apps with commands usable at [place], ordered by name (as Discord orders the apps it lists, so the
     * offsets Discord computes from each app's command count match). Blocks: call it off the main thread.
     */
    fun appsAt(place: Place, refresh: Boolean, commandType: Int = SLASH): Loaded {
        var complete = true
        fun load(route: String, refresh: Boolean): JSONObject? {
            val got = get(route, refresh)
            if (!got.current) complete = false
            return got.json
        }
        val byId = LinkedHashMap<String, App>()
        when (place) {
            is Place.Server -> {
                add(byId, load("/guilds/${place.guildId}/application-command-index", refresh), commandType) { cmd, app ->
                    inContext(cmd, GUILD) && allowedInServer(cmd, app, place)
                }
                // Apps installed to the account work in every server, if their commands allow it.
                add(byId, load(USER_INDEX, refresh), commandType) { cmd, app ->
                    userInstalled(cmd) && inContext(cmd, GUILD) && allowedInServer(cmd, app, place)
                }
            }
            is Place.Private -> {
                // In a bot's DM: that bot's commands. In a group DM: the apps added to it. A DM with a person has
                // no index of its own; asking for one anyway cost a request that failed and was asked again.
                if (place.hasIndex) {
                    add(byId, load("/channels/${place.channelId}/application-command-index", refresh), commandType) { cmd, _ ->
                        inContext(cmd, BOT_DM) || inContext(cmd, PRIVATE_CHANNEL)
                    }
                }
                add(byId, load(USER_INDEX, refresh), commandType) { cmd, app ->
                    userInstalled(cmd) && (
                        inContext(cmd, PRIVATE_CHANNEL) ||
                            (inContext(cmd, BOT_DM) && app.optString("bot_id", app.optString("id")) == place.botId.toString())
                        )
                }
            }
        }
        // String order, like Discord's own sort of the apps it lists.
        return Loaded(byId.values.sortedWith(Comparator { a, b -> a.name.compareTo(b.name) }), complete)
    }

    /** The commands of [apps] in their order (Discord's "discover" list pages through this). */
    fun commandsOf(apps: List<App>): List<JSONObject> {
        val all = ArrayList<JSONObject>()
        for (app in apps) all.addAll(app.commands)
        return all
    }

    private fun add(byId: MutableMap<String, App>, index: JSONObject?, commandType: Int, keep: (JSONObject, JSONObject) -> Boolean) {
        index ?: return
        val apps = HashMap<String, JSONObject>()
        val appList = index.optJSONArray("applications") ?: JSONArray()
        var i = 0
        while (i < appList.length()) {
            val app = appList.optJSONObject(i++) ?: continue
            apps[app.optString("id")] = app
        }
        val commands = HashMap<String, ArrayList<JSONObject>>()
        val list = index.optJSONArray("application_commands") ?: JSONArray()
        i = 0
        while (i < list.length()) {
            val cmd = list.optJSONObject(i++) ?: continue
            // One kind at a time: slash commands (1) for the picker, user and message commands (2, 3) for Message
            // apps, activity Entry Points (4) for Activities in a chat.
            if (cmd.optInt("type", SLASH) != commandType) continue
            val app = apps[cmd.optString("application_id")] ?: continue
            if (!keep(cmd, app)) continue
            commands.getOrPut(app.optString("id")) { ArrayList() }.add(cmd)
        }
        for ((appId, cmds) in commands) {
            val existing = byId[appId]
            val merged = ArrayList(existing?.commands ?: emptyList())
            val ids = HashSet<String>()
            for (c in merged) ids.add(c.optString("id"))
            for (c in cmds) if (ids.add(c.optString("id"))) merged.add(c)
            merged.sortWith(Comparator { a, b -> a.optString("name").compareTo(b.optString("name")) })
            byId[appId] = App(existing?.json ?: apps.getValue(appId), merged)
        }
    }

    /**
     * An index: from memory while it's recent (a refresh still reuses one from the last few seconds, as Discord asks
     * again on every channel switch), else from Discord. When Discord can't be reached or refuses for now (rate
     * limits, often right after starting), the last copy is used, from memory or from the disk.
     */
    private fun get(route: String, refresh: Boolean): Got {
        fresh(route, refresh)?.let { return it }
        // Discord asks for several things at once (the apps, recently used commands, a page): one download per
        // index, the others wait for it and use its result, instead of each asking and being rate limited.
        val lock = locks.getOrPut(route) { Any() }
        synchronized(lock) {
            fresh(route, refresh)?.let { return it }
            return download(route)
        }
    }

    /** The index from memory when it's recent enough, else null. */
    private fun fresh(route: String, refresh: Boolean): Got? {
        val cached = cache[route] ?: return null
        val age = SystemClock.elapsedRealtime() - cached.at
        return if (age < REUSE_MS || (!refresh && age < MAX_AGE_MS)) Got(cached.json, true) else null
    }

    /** The last copy (memory, then disk), marked not current so the caller asks again later. */
    private fun lastCopy(route: String): Got? {
        val json = cache[route]?.json ?: read(route) ?: return null
        return Got(json, false)
    }

    private fun download(route: String): Got {
        val cached = cache[route]
        // Still rate limited: Discord isn't asked again before it said to, the last copy shows right away.
        val until = limitedUntil[route] ?: 0L
        if (SystemClock.elapsedRealtime() < until) lastCopy(route)?.let { return it }
        var tries = 0
        while (true) {
            tries++
            val request = Http.Request.newDiscordRNRequest(route, "GET")
            var waitMs = 0L
            try {
                request.setRequestTimeout(15_000)
                request.execute()
                val status = request.conn.responseCode
                when {
                    status / 100 == 2 -> {
                        val text = IOUtils.readAsText(request.conn.inputStream)
                        val json = JSONObject(text)
                        cache[route] = Cached(SystemClock.elapsedRealtime(), json)
                        write(route, text)
                        return Got(json, true)
                    }
                    // No index here (a place you can't use commands in, or any other refusal but a rate limit): no
                    // commands, remembered like an answer, so it isn't asked again and again.
                    status / 100 == 4 && status != 429 -> {
                        if (status != 403 && status != 404) logger.warn("$route: HTTP $status")
                        cache[route] = Cached(SystemClock.elapsedRealtime(), null)
                        return Got(null, true)
                    }
                    status == 429 -> {
                        val body = request.conn.errorStream?.let { IOUtils.readAsText(it) } ?: ""
                        val retryAfter = try {
                            JSONObject(body).optDouble("retry_after", 1.0)
                        } catch (_: Exception) {
                            1.0
                        }
                        waitMs = (retryAfter * 1000).toLong() + 100
                        limitedUntil[route] = SystemClock.elapsedRealtime() + waitMs
                        logger.warn("$route: rate limited for ${retryAfter}s")
                        // With a copy to show, it shows now (the caller asks again later) instead of after the wait.
                        lastCopy(route)?.let { return it }
                    }
                    status >= 500 -> waitMs = 1000L * tries
                    else -> logger.warn("$route: HTTP $status")
                }
            } catch (e: Throwable) {
                logger.warn("$route: ${e.javaClass.simpleName}: ${e.message}")
                waitMs = 1000L * tries
            } finally {
                request.close()
            }
            if (waitMs <= 0 || waitMs > MAX_WAIT_MS || tries >= MAX_TRIES) break
            Thread.sleep(waitMs)
        }
        val old = cached?.json ?: read(route)
        return Got(old, false)
    }

    private fun fileFor(route: String): File? = saved?.let { File(it, route.trim('/').replace('/', '_') + ".json") }

    private fun write(route: String, text: String) {
        try {
            val file = fileFor(route) ?: return
            file.parentFile?.mkdirs()
            val part = File(file.path + ".part")
            part.writeText(text)
            if (!part.renameTo(file)) part.delete()
        } catch (e: Exception) {
            logger.warn("Could not save $route: $e")
        }
    }

    private fun read(route: String): JSONObject? = try {
        fileFor(route)?.takeIf { it.exists() }?.let { JSONObject(it.readText()) }
    } catch (_: Exception) {
        null
    }

    // region filtering

    private fun userInstalled(cmd: JSONObject): Boolean {
        val types = cmd.optJSONArray("integration_types") ?: return true
        return contains(types, USER_INSTALL)
    }

    /** Whether [cmd] can be used in this kind of place (`contexts`; none listed means anywhere). */
    private fun inContext(cmd: JSONObject, context: Int): Boolean {
        val contexts = cmd.optJSONArray("contexts") ?: return true
        return contains(contexts, context)
    }

    /**
     * A server's own rules for commands: the app's and command's permission overrides (for you, your roles, and
     * the channel), then the command's default member permissions. As the web app checks them.
     */
    private fun allowedInServer(cmd: JSONObject, app: JSONObject, place: Place.Server): Boolean {
        val guildId = place.guildId
        val channelOk = channelAllowed(cmd.optJSONObject("permissions"), place, guildId)
            ?: channelAllowed(app.optJSONObject("permissions"), place, guildId)
            ?: true
        if (!channelOk) return false
        // The command's own override for you or your roles wins; an allow there skips the default permissions.
        when (memberAllowed(cmd.optJSONObject("permissions"), guildId)) {
            false -> return false
            true -> return true
            null -> if (memberAllowed(app.optJSONObject("permissions"), guildId) == false) return false
        }
        val defaults = cmd.opt("default_member_permissions")
        if (defaults == null || defaults == JSONObject.NULL) return true
        val required = defaults.toString().toLongOrNull() ?: return true
        val mine = StoreStream.getPermissions().permissionsByChannel[place.channelId] ?: return true
        // Right after starting, permissions can be worked out before your roles are in: don't hide anything then.
        val me = StoreStream.getUsers().me?.id ?: return true
        if (StoreStream.getGuilds().getMember(guildId, me) == null) return true
        if (mine and ADMINISTRATOR != 0L) return true
        // "0" means only administrators.
        return required != 0L && mine and required == required
    }

    private fun channelAllowed(permissions: JSONObject?, place: Place.Server, guildId: Long): Boolean? {
        val channels = permissions?.optJSONObject("channels") ?: return null
        if (channels.has(place.channelId.toString())) return channels.optBoolean(place.channelId.toString())
        // guild id - 1 stands for every channel.
        val all = (guildId - 1).toString()
        return if (channels.has(all)) channels.optBoolean(all) else null
    }

    private fun memberAllowed(permissions: JSONObject?, guildId: Long): Boolean? {
        permissions ?: return null
        if (permissions.has("user")) return permissions.optBoolean("user")
        val roles = permissions.optJSONObject("roles") ?: return null
        val me = StoreStream.getUsers().me?.id ?: return null
        val mine = ArrayList<Long>()
        mine.add(guildId) // @everyone
        // Before your server profile has loaded, your roles aren't known: nothing is hidden for them yet.
        val member = StoreStream.getGuilds().getMember(guildId, me) ?: return null
        member.roles?.let { mine.addAll(it) }
        var denied = false
        for (role in mine) {
            val key = role.toString()
            if (!roles.has(key)) continue
            if (roles.optBoolean(key)) return true
            denied = true
        }
        return if (denied) false else null
    }

    private fun contains(array: JSONArray, value: Int): Boolean {
        var i = 0
        while (i < array.length()) if (array.optInt(i++, -1) == value) return true
        return false
    }

    // endregion

    // Application command types
    const val SLASH = 1
    const val USER_COMMAND = 2
    const val MESSAGE_COMMAND = 3

    private const val USER_INDEX = "/users/@me/application-command-index"
    private const val MAX_AGE_MS = 60_000L
    private const val REUSE_MS = 30_000L
    private const val MAX_TRIES = 3
    private const val MAX_WAIT_MS = 10_000L

    // Interaction context types
    private const val GUILD = 0
    private const val BOT_DM = 1
    private const val PRIVATE_CHANNEL = 2

    /** Application integration type: installed to a user. */
    private const val USER_INSTALL = 1
    private const val ADMINISTRATOR = 8L
}
