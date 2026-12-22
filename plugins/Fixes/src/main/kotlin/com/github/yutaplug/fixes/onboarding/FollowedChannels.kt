package com.github.yutaplug.fixes.onboarding

import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.api.GatewayAPI
import com.aliucord.api.SettingsAPI
import com.aliucord.utils.SerializedName
import com.discord.api.channel.Channel
import com.discord.stores.StoreStream
import com.github.yutaplug.fixes.CaptchaRequests
import com.github.yutaplug.fixes.OpenActivities
import com.github.yutaplug.fixes.channellist.ChannelListParts
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Which channels you follow in each server, and whether the server's list hides the others.
 *
 * Both are flags of your settings for the server (docs.discord.food: User Guild Settings): [HIDE_OTHERS] and [SHOW_ALL]
 * on the server, [FOLLOWED] on the overrides of a channel or category. 126.21 keeps the overrides' flags but drops the
 * server's, so those are read from READY and USER_GUILD_SETTINGS_UPDATE, and saved to be known before READY arrives.
 *
 * Changes show at once and are sent together a moment later. They count over Discord's store until it has had time to
 * receive them.
 */
internal class FollowedChannels(private val settings: SettingsAPI, private val logger: Logger) {
    class ServerEntry(
        @SerializedName("guild_id") val guildId: Long? = null,
        @SerializedName("flags") val flags: Int? = null,
    )

    class ServerEntries(
        @SerializedName("entries") val entries: List<ServerEntry>? = null,
        @SerializedName("partial") val partial: Boolean? = null,
    )

    class ReadySettings(@SerializedName("user_guild_settings") val servers: ServerEntries? = null)

    /** The flags of each server that has any. */
    private val serverFlags = ConcurrentHashMap<Long, Int>()

    /** Changes Discord's store doesn't have yet. */
    private val changedChannels = ConcurrentHashMap<Long, ConcurrentHashMap<Long, Boolean>>()
    private val changedHiding = ConcurrentHashMap<Long, Boolean>()

    /** Only touched on the main thread: the servers with changes to send, and those being sent. */
    private val unsent = HashMap<Long, Runnable>()
    private val sending = HashSet<Long>()

    @Volatile private var running = false

    /** Told on the main thread when a change couldn't be saved and was taken back, for the open page. */
    var onTakenBack: (() -> Unit)? = null

    fun start() {
        running = true
        try {
            val saved = JSONObject(settings.getString(SAVED_KEY, "{}"))
            for (id in saved.keys()) serverFlags[id.toLong()] = saved.getInt(id)
        } catch (e: Throwable) {
            logger.warn("Couldn't read the saved server flags: $e")
        }
        GatewayAPI.onEvent("READY", ReadySettings::class.java) { ready ->
            val servers = ready.servers ?: return@onEvent
            val entries = servers.entries ?: return@onEvent
            if (!running) return@onEvent
            if (servers.partial != true) serverFlags.clear()
            for (entry in entries) take(entry)
            saveFlags()
            ChannelListParts.refreshList()
        }
        GatewayAPI.onEvent("USER_GUILD_SETTINGS_UPDATE", ServerEntry::class.java) { entry ->
            if (!running || entry.guildId == null) return@onEvent
            if (take(entry)) saveFlags()
            // Discord's own store handles the event too, around the same time; the list is drawn once it has.
            Utils.mainThread.postDelayed({ if (running) ChannelListParts.refreshList() }, STORE_DELAY_MS)
        }
    }

    fun stop() {
        running = false
        onTakenBack = null
        try {
            val ours = setOf(ReadySettings::class.java, ServerEntry::class.java)
            val registered = GatewayAPI::class.java.getMethod("getRegisteredEventListeners").invoke(GatewayAPI) as MutableList<*>
            val typeOf = Class.forName("com.aliucord.api.GatewayAPI\$RegisteredEventListener").getMethod("getType")
            registered.removeAll { it != null && typeOf.invoke(it) in ours }
        } catch (e: Throwable) {
            logger.error("Couldn't remove the gateway listeners", e)
        }
        Utils.mainThread.post {
            for (runnable in unsent.values) Utils.mainThread.removeCallbacks(runnable)
            unsent.clear()
            changedChannels.clear()
            changedHiding.clear()
        }
    }

    private fun take(entry: ServerEntry): Boolean {
        val id = entry.guildId ?: return false
        val flags = entry.flags ?: return false
        return if (flags == 0) serverFlags.remove(id) != null else serverFlags.put(id, flags) != flags
    }

    private fun saveFlags() {
        val json = JSONObject()
        for ((id, flags) in serverFlags) json.put(id.toString(), flags)
        settings.setString(SAVED_KEY, json.toString())
    }

    // region reading

    /** Whether [guildId]'s channel list shows only the channels you follow. */
    fun hidesOthers(guildId: Long): Boolean = changedHiding[guildId] ?: hides(serverFlags[guildId] ?: 0)

    private fun hides(flags: Int) = flags and HIDE_OTHERS != 0 && flags and SHOW_ALL == 0

    /** Every server whose list shows only the channels you follow. */
    fun hidingServers(): Set<Long> {
        val found = HashSet<Long>()
        for ((id, flags) in serverFlags) if (hides(flags)) found.add(id)
        for ((id, hiding) in changedHiding) if (hiding) found.add(id) else found.remove(id)
        return found
    }

    /** The channels and categories you follow in [guildId]. */
    fun followedIn(guildId: Long): Set<Long> {
        val found = HashSet<Long>()
        for ((id, flags) in storedFlags(guildId)) if (flags and FOLLOWED != 0) found.add(id)
        changedChannels[guildId]?.let { changes ->
            for ((id, followed) in changes) if (followed) found.add(id) else found.remove(id)
        }
        return found
    }

    /** The flags of [guildId]'s channel overrides, as Discord's store has them. */
    private fun storedFlags(guildId: Long): Map<Long, Int> {
        val found = HashMap<Long, Int>()
        val overrides = StoreStream.getUserGuildSettings().guildSettings[guildId]?.channelOverrides ?: return found
        for (override in overrides) if (override.flags != 0) found[override.channelId] = override.flags
        return found
    }

    // endregion

    // region changing (on the main thread)

    /**
     * Follows or unfollows a channel or category. In a server that shows every channel, the first change starts
     * hiding: all its channels are followed first, so only what was unticked disappears.
     */
    fun set(guildId: Long, id: Long, followed: Boolean) {
        val changes = changesOf(guildId)
        if (!hidesOthers(guildId)) {
            changedHiding[guildId] = true
            val permissions = StoreStream.getPermissions().permissionsByChannel
            for (channel in StoreStream.getChannels().getChannelsForGuild(guildId).values) {
                if (channel.D() == Channel.CATEGORY) {
                    changes[channel.k()] = false
                } else if (ServerChannels.canSee(channel, permissions)) {
                    changes[channel.k()] = true
                }
            }
        }
        changes[id] = followed
        changed(guildId)
    }

    /** Follows [ids]. With [hideOthers], the server starts listing only what you follow. */
    fun follow(guildId: Long, ids: Collection<Long>, hideOthers: Boolean) {
        val already = followedIn(guildId)
        val added = ids.filter { it !in already }
        val startHiding = hideOthers && !hidesOthers(guildId)
        if (added.isEmpty() && !startHiding) return
        if (startHiding) changedHiding[guildId] = true
        val changes = changesOf(guildId)
        for (id in added) changes[id] = true
        changed(guildId)
    }

    /** Lists only the followed channels of [guildId], or every one. */
    fun setHidesOthers(guildId: Long, hide: Boolean) {
        if (hide == hidesOthers(guildId)) return
        changedHiding[guildId] = hide
        changed(guildId)
    }

    private fun changesOf(guildId: Long): ConcurrentHashMap<Long, Boolean> =
        changedChannels[guildId] ?: ConcurrentHashMap<Long, Boolean>().also { changedChannels[guildId] = it }

    private fun changed(guildId: Long) {
        ChannelListParts.refreshList()
        unschedule(guildId)
        val send = Runnable { send(guildId) }
        unsent[guildId] = send
        Utils.mainThread.postDelayed(send, SEND_DELAY_MS)
    }

    private fun unschedule(guildId: Long) {
        unsent.remove(guildId)?.let { Utils.mainThread.removeCallbacks(it) }
    }

    private fun send(guildId: Long) {
        // Another change is on its way: this one is sent once that's answered.
        if (guildId in sending) return
        unschedule(guildId)
        val body = JSONObject()
        changedHiding[guildId]?.let { hide ->
            val others = (serverFlags[guildId] ?: 0) and (HIDE_OTHERS or SHOW_ALL).inv()
            body.put("flags", others or (if (hide) HIDE_OTHERS else SHOW_ALL))
        }
        val changes = changedChannels[guildId]
        if (changes != null && changes.isNotEmpty()) {
            val stored = storedFlags(guildId)
            val overrides = JSONObject()
            // Also those Discord's store seems to have: an answer to an earlier request may still be on its way to it.
            for ((id, followed) in changes) {
                var others = (stored[id] ?: 0) and FOLLOWED.inv()
                // Unfollowing a channel also unpins it, like in newer Discord.
                if (!followed) others = others and ChannelListParts.FAVORITED.inv()
                overrides.put(id.toString(), JSONObject().put("flags", if (followed) others or FOLLOWED else others))
            }
            body.put("channel_overrides", overrides)
        }
        if (body.length() == 0) return
        sending.add(guildId)
        CaptchaRequests.send({ OpenActivities.front() }, logger, "/users/@me/guilds/$guildId/settings", "PATCH", body) { answer, error ->
            sending.remove(guildId)
            if (running) answered(guildId, answer, error)
        }
    }

    private fun answered(guildId: Long, answer: String?, error: String?) {
        if (error != null) {
            unschedule(guildId)
            forget(guildId)
            Utils.showToast("Couldn't save your channels: $error")
            onTakenBack?.invoke()
            return
        }
        try {
            val flags = JSONObject(answer ?: "").optInt("flags", -1)
            if (flags >= 0 && take(ServerEntry(guildId, flags))) saveFlags()
        } catch (e: Throwable) {
            logger.warn("Couldn't read the saved settings: $e")
        }
        if (unsent.containsKey(guildId)) {
            send(guildId)
            return
        }
        Utils.mainThread.postDelayed(
            { if (running && guildId !in sending && !unsent.containsKey(guildId)) forget(guildId) },
            CONFIRM_DELAY_MS,
        )
    }

    /** From here on, what Discord's store says counts. */
    private fun forget(guildId: Long) {
        changedChannels.remove(guildId)
        changedHiding.remove(guildId)
        ChannelListParts.refreshList()
    }

    // endregion

    private companion object {
        /** OPT_IN_ENABLED, on a channel override. */
        const val FOLLOWED = 1 shl 12

        /** OPT_IN_CHANNELS_OFF and OPT_IN_CHANNELS_ON, on the server. */
        const val SHOW_ALL = 1 shl 13
        const val HIDE_OTHERS = 1 shl 14

        const val SAVED_KEY = "onboardingServerFlags"
        const val SEND_DELAY_MS = 800L
        const val STORE_DELAY_MS = 400L
        const val CONFIRM_DELAY_MS = 3_000L
    }
}
