package com.github.yutaplug.fixes.slashcommands

import com.discord.models.member.GuildMember
import com.discord.models.user.User
import com.discord.stores.StoreStream

/**
 * How an app with a bot is named and pictured, like newer Discord does: as its bot's account (its nickname and avatar
 * in the server, else its display name or username and its avatar), else the app's name and icon. The command index
 * names only the app (which can differ from its bot's name) and leaves the bot out, so 126.21's picker showed the
 * app's name with Discord's default avatar.
 *
 * The bot is Discord's own user with the app's id (a bot's id is its app's), from the user and member stores; bots it
 * hasn't loaded are asked for from the gateway ([loadMembers]).
 */
internal object BotLooks {
    private val logger = com.aliucord.Logger("Fixes/SlashCommands")

    /** Bots already asked for from the gateway, by "server:bot", so each is asked for once. */
    private val asked = LinkedHashSet<String>()

    /** A bot's name and picture (null: none of its own) as last found, by "server:bot". */
    private class Look(val name: String?, val picture: String?)

    /**
     * Looks found, so they stay after Discord unloads the bot again (it drops members it isn't showing, and the bot
     * went back to the app's name and icon after a while). Bounded: the oldest are forgotten.
     */
    private val found = object : LinkedHashMap<String, Look>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Look>) = size > MAX_ASKED
    }

    /** The bot's name, or null when Discord doesn't know the bot (then the app's name stays). */
    fun nameOf(botId: Long, guildId: Long?): String? = lookOf(botId, guildId)?.name

    /** The bot's picture, or null when it has none of its own (then the app's icon, or Discord's default, stays). */
    fun pictureOf(botId: Long, guildId: Long?): String? = lookOf(botId, guildId)?.picture

    private fun lookOf(botId: Long, guildId: Long?): Look? {
        val key = "${guildId ?: 0L}:$botId"
        val member = member(guildId, botId)
        val user = user(botId)
        if (member == null && user == null) return synchronized(found) { found[key] }
        val name = member?.nick?.takeIf { it.isNotEmpty() }
            ?: user?.let { globalName(it) ?: it.username?.takeIf { name -> name.isNotEmpty() } }
            ?: synchronized(found) { found[key]?.name }
        val picture = member?.avatarHash?.takeIf { it.isNotEmpty() }?.let { "$CDN/guilds/$guildId/users/$botId/avatars/$it.png?size=128" }
            ?: user?.avatar?.takeIf { it.isNotEmpty() }?.let { "$CDN/avatars/$botId/$it.png?size=128" }
            ?: if (user == null) synchronized(found) { found[key]?.picture } else null
        val look = Look(name, picture)
        synchronized(found) { found[key] = look }
        return look
    }

    fun nameOf(app: CommandIndex.App, guildId: Long?): String = app.botId.takeIf { it > 0 }?.let { nameOf(it, guildId) } ?: app.name

    fun iconOf(app: CommandIndex.App, guildId: Long?): String {
        val id = app.botId.takeIf { it > 0 }
        id?.let { pictureOf(it, guildId) }?.let { return it }
        val icon = app.json.optString("icon")
        if (icon.isNotEmpty() && icon != "null") return "$CDN/app-icons/${app.id}/$icon.png?size=128"
        return "$CDN/embed/avatars/${((id ?: 0L) shr 22) % 6}.png"
    }

    /** Asks the gateway for the bots of [apps] that Discord hasn't loaded in [guildId] (once each). How many it asked for. */
    fun loadMembers(guildId: Long?, apps: List<CommandIndex.App>): Int {
        if (guildId == null || guildId <= 0) return 0
        val missing = ArrayList<Long>()
        synchronized(asked) {
            for (app in apps) {
                val id = app.botId.takeIf { it > 0 } ?: continue
                if (member(guildId, id) != null || !asked.add("$guildId:$id")) continue
                missing.add(id)
            }
            // Bounded: the oldest are forgotten (and may be asked for again).
            val iterator = asked.iterator()
            while (asked.size > MAX_ASKED && iterator.hasNext()) {
                iterator.next()
                iterator.remove()
            }
        }
        if (missing.isEmpty()) return 0
        try {
            var at = 0
            while (at < missing.size) {
                StoreStream.getGatewaySocket().requestGuildMembers(guildId, null, missing.subList(at, Math.min(at + PAGE, missing.size)))
                at += PAGE
            }
        } catch (e: Throwable) {
            logger.warn("Couldn't ask for the server's bots: $e")
        }
        return missing.size
    }

    fun clear() {
        synchronized(asked) { asked.clear() }
        synchronized(found) { found.clear() }
        synchronized(globalNameGetters) { globalNameGetters.clear() }
    }

    private fun member(guildId: Long?, botId: Long): GuildMember? {
        if (guildId == null || guildId <= 0) return null
        return try {
            StoreStream.getGuilds().members[guildId]?.get(botId)
        } catch (_: Throwable) {
            null
        }
    }

    internal fun user(id: Long): User? = try {
        StoreStream.getUsers().users[id]
    } catch (_: Throwable) {
        null
    }

    /** The getter of the display name Aliucord adds to each user class, or null without one (looked up once per class). */
    private val globalNameGetters = HashMap<Class<*>, java.lang.reflect.Method?>()

    /** The display name Aliucord adds to Discord's users (read by reflection: the compile-time jar lacks it). */
    private fun globalName(user: User): String? {
        val getter = synchronized(globalNameGetters) {
            globalNameGetters.getOrPut(user.javaClass) {
                try {
                    user.javaClass.getMethod("getGlobalName")
                } catch (_: Throwable) {
                    null
                }
            }
        } ?: return null
        return try {
            (getter.invoke(user) as String?)?.takeIf { it.isNotEmpty() }
        } catch (_: Throwable) {
            null
        }
    }

    private const val CDN = "https://cdn.discordapp.com"
    private const val MAX_ASKED = 300
    private const val PAGE = 100
}
