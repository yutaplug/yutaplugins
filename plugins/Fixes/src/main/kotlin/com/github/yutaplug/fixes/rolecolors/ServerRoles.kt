package com.github.yutaplug.fixes.rolecolors

import com.aliucord.Http
import com.aliucord.Logger
import com.aliucord.Utils
import org.json.JSONObject
import java.util.Collections

/**
 * What the role editor needs that 126.21 doesn't keep: whether a server may use gradient role colors (its
 * `ENHANCED_ROLE_COLORS` feature, which 126.21's feature enum doesn't know, so Gson drops it) and each role's
 * `colors`. Both come from `GET /guilds/{id}`, read when a role editor opens, and kept for a few servers.
 */
internal object ServerRoles {
    class Server(val enhanced: Boolean, val roles: MutableMap<Long, RoleColors>)

    private val servers: MutableMap<Long, Server> = Collections.synchronizedMap(
        object : LinkedHashMap<Long, Server>(8, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Server>?) = size > MAX_SERVERS
        },
    )

    /** Servers being read now, with what waits for each, so an editor that's configured again doesn't ask twice. */
    private val loading = HashMap<Long, MutableList<() -> Unit>>()

    fun of(guildId: Long): Server? = servers[guildId]

    fun colorsOf(guildId: Long, roleId: Long): RoleColors? = servers[guildId]?.roles?.get(roleId)

    fun remember(guildId: Long, roleId: Long, colors: RoleColors) {
        servers[guildId]?.roles?.put(roleId, colors)
    }

    /** Reads the server again off the main thread, then runs [done] on the main thread. */
    fun load(guildId: Long, logger: Logger, done: () -> Unit) {
        synchronized(loading) {
            val waiting = loading[guildId]
            if (waiting != null) {
                waiting.add(done)
                return
            }
            loading[guildId] = arrayListOf(done)
        }
        Utils.threadPool.execute {
            try {
                val guild = JSONObject(request("/guilds/$guildId", "GET", null, logger))
                val features = guild.optJSONArray("features")
                var enhanced = false
                var i = 0
                while (features != null && i < features.length()) {
                    if (features.optString(i++) == FEATURE) enhanced = true
                }
                val roles = HashMap<Long, RoleColors>()
                val list = guild.optJSONArray("roles")
                i = 0
                while (list != null && i < list.length()) {
                    val role = list.optJSONObject(i++) ?: continue
                    val id = role.optString("id").toLongOrNull() ?: continue
                    roles[id] = RoleColors.parse(role.optJSONObject("colors"))
                        ?: RoleColors(role.optInt("color"), null, null)
                }
                servers[guildId] = Server(enhanced, Collections.synchronizedMap(roles))
            } catch (e: Throwable) {
                logger.warn("Couldn't read server $guildId's roles: ${e.message}")
            }
            val waiting = synchronized(loading) { loading.remove(guildId) } ?: return@execute
            Utils.mainThread.post { for (each in waiting) each() }
        }
    }

    /**
     * Saves a role's [colors] with `PATCH /guilds/{id}/roles/{id}`, off the main thread. [done] gets null when it
     * worked, or Discord's reason, on the main thread.
     */
    fun save(guildId: Long, roleId: Long, colors: RoleColors, logger: Logger, done: (String?) -> Unit) {
        Utils.threadPool.execute {
            val error = try {
                val body = JSONObject().put("colors", colors.toJson())
                val role = JSONObject(request("/guilds/$guildId/roles/$roleId", "PATCH", body, logger))
                remember(guildId, roleId, RoleColors.parse(role.optJSONObject("colors")) ?: colors)
                null
            } catch (e: Throwable) {
                e.message ?: "Couldn't save the role's colors"
            }
            Utils.mainThread.post { done(error) }
        }
    }

    fun clear() {
        servers.clear()
    }

    private fun request(route: String, method: String, body: JSONObject?, logger: Logger): String {
        Http.Request.newDiscordRNRequest(route, method).use { request ->
            request.setRequestTimeout(20_000)
            val response = if (body == null) {
                request.execute()
            } else {
                request.setHeader("Content-Type", "application/json")
                request.executeWithBody(body.toString())
            }
            if (response.ok()) return response.text()
            val raw = try {
                request.conn.errorStream?.bufferedReader()?.use { it.readText() }
            } catch (_: Throwable) {
                null
            }
            logger.warn("$method $route: HTTP ${response.statusCode} $raw")
            val message = try {
                JSONObject(raw ?: "").optString("message")
            } catch (_: Throwable) {
                ""
            }
            throw IllegalStateException(if (message.isEmpty()) "Discord refused it (HTTP ${response.statusCode})" else message)
        }
    }

    const val FEATURE = "ENHANCED_ROLE_COLORS"
    private const val MAX_SERVERS = 8
}
