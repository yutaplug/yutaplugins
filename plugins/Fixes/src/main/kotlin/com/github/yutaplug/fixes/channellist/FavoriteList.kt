package com.github.yutaplug.fixes.channellist

import android.util.Base64
import com.aliucord.Http
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.api.GatewayAPI
import com.aliucord.api.SettingsAPI
import com.aliucord.utils.IOUtils
import com.discord.stores.StoreStream
import com.github.yutaplug.fixes.ProtoMessage
import com.aliucord.utils.SerializedName
import org.json.JSONObject
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

/**
 * Favorite channels as desktop Discord keeps them: the `favorites` section (15) of your account's settings
 * (`PreloadedUserSettings`, `/users/@me/settings-proto/1`), which its Favorites server shows. They're separate from
 * pins (the FAVORITED flag of a channel's notification settings, see [ChannelListParts]).
 *
 * Discord 126.21 doesn't know this section, so it's read here when the fix starts and kept up to date from the
 * gateway's USER_SETTINGS_PROTO_UPDATE (changes from other devices). Saving sends the whole section, every entry and
 * field kept as Discord wrote it (categories, nicknames, the thread options), with only the favorite added or removed.
 *
 * Without Nitro, Discord keeps only 3 favorites on the account and refuses more (Missing Access). With [device] set
 * (the "Only on this device" option), favorites are kept in Fixes' settings instead, a list per account, with no
 * limit and nothing sent to Discord. An account's list starts as a copy of its favorites on the account, so turning
 * the option on loses none; the account's own favorites are left as they are.
 */
internal object FavoriteList {
    private val logger = Logger("Fixes/Favorites")

    /** Where favorites are kept while "Only on this device" is on; null keeps them on the account. */
    @Volatile var device: SettingsAPI? = null

    /** The device list of the account it was read for, by that account's id. */
    @Volatile private var deviceList: Pair<Long, MutableSet<Long>>? = null

    /** The `favorites` section as last read, or null before it's loaded. */
    @Volatile private var section: ProtoMessage? = null

    /** Favorites changed here and not saved yet, by channel id: shown right away. */
    private val pending = ConcurrentHashMap<Long, Boolean>()

    /** Called on the main thread when favorites change (loaded, saved, or changed on another device). */
    @Volatile var onChange: (() -> Unit)? = null

    @Volatile private var running = false
    private var listening = false

    fun start() {
        running = true
        if (!listening) {
            listening = true
            GatewayAPI.onEvent("USER_SETTINGS_PROTO_UPDATE", SettingsUpdate::class.java) { update ->
                if (!running) return@onEvent
                val payload = update.settings ?: return@onEvent
                if (payload.type != PRELOADED || payload.proto == null) return@onEvent
                try {
                    // A partial update only has the sections that changed.
                    val favorites = ProtoMessage.read(Base64.decode(payload.proto, Base64.DEFAULT)).child(FAVORITES)
                    if (favorites != null || !update.partial) changed(favorites ?: ProtoMessage.EMPTY)
                } catch (e: Throwable) {
                    logger.warn("Couldn't read a settings update: $e")
                }
            }
        }
        Utils.threadPool.execute { load() }
    }

    /**
     * Reads the favorites, trying again a few times: at startup this can run before Discord has logged in, and the
     * request is refused (401), which left the favorites unknown until the next restart.
     */
    private fun load() {
        var attempt = 0
        while (running) {
            try {
                changed(ProtoMessage.read(request("GET", null)).child(FAVORITES) ?: ProtoMessage.EMPTY)
                if (attempt > 0) logger.info("Loaded your favorite channels on try ${attempt + 1}")
                return
            } catch (e: Throwable) {
                if (++attempt >= LOAD_TRIES) {
                    logger.warn("Couldn't load your favorite channels: ${e.message}")
                    return
                }
                try {
                    Thread.sleep(attempt * 3_000L)
                } catch (_: InterruptedException) {
                    return
                }
            }
        }
    }

    fun stop() {
        running = false
        section = null
        layout = null
        deviceList = null
        pending.clear()
    }

    private fun changed(favorites: ProtoMessage) {
        section = favorites
        Utils.mainThread.post { onChange?.invoke() }
    }

    // region reading

    /** A favorite: the channel's id and its entry ([type]: 1 a channel, 2 a category of favorites). */
    private class Entry(val channelId: Long, val type: Int, val position: Int, val whole: ProtoMessage)

    private fun entries(favorites: ProtoMessage): List<Entry> {
        val out = ArrayList<Entry>()
        for (pair in favorites.children(1)) {
            val id = pair.fixed64(1) ?: continue
            val value = pair.child(2) ?: ProtoMessage.EMPTY
            out.add(Entry(id, (value.number(2) ?: 0L).toInt(), (value.number(3) ?: 0L).toInt(), pair))
        }
        return out
    }

    fun isFavorite(channelId: Long): Boolean {
        device?.let { store -> return deviceIds(store)?.contains(channelId) == true }
        pending[channelId]?.let { return it }
        val favorites = section ?: return false
        for (entry in entries(favorites)) if (entry.channelId == channelId && entry.type != CATEGORY) return true
        return false
    }

    /** Every favorite server channel, by server (DMs and categories of favorites aren't listed). */
    fun byGuild(): Map<Long, Set<Long>> {
        val ids = HashSet<Long>()
        val store = device
        if (store != null) {
            deviceIds(store)?.let { synchronized(it) { ids.addAll(it) } }
        } else {
            section?.let { favorites -> for (entry in entries(favorites)) if (entry.type != CATEGORY) ids.add(entry.channelId) }
            for ((id, wanted) in pending) if (wanted) ids.add(id) else ids.remove(id)
        }
        val channels = StoreStream.getChannels()
        val found = HashMap<Long, MutableSet<Long>>()
        for (id in ids) {
            val guildId = channels.getChannel(id)?.i() ?: continue
            if (guildId != 0L) found.getOrPut(guildId) { HashSet() }.add(id)
        }
        return found
    }

    /** The layout last worked out, with the section it's from. */
    @Volatile private var layout: Pair<ProtoMessage, FavoriteLayout>? = null

    /**
     * The account's categories of favorites, and where each favorite goes. One that was just added has no place until
     * it's saved, nor has one that's only on this device.
     */
    fun layout(): FavoriteLayout {
        val favorites = section ?: return FavoriteLayout.EMPTY
        layout?.let { (from, known) -> if (from === favorites) return known }
        return FavoriteLayout.of(favorites).also { layout = favorites to it }
    }

    // endregion

    // region saving

    /**
     * The current account's favorites on this device, read once per account. An account without a list yet gets a
     * copy of its favorites on the account, once those are loaded; until then it has none (null).
     */
    private fun deviceIds(store: SettingsAPI): MutableSet<Long>? {
        val me = try {
            StoreStream.getUsers().me?.id
        } catch (_: Throwable) {
            null
        } ?: return null
        deviceList?.let { (account, ids) -> if (account == me) return ids }
        val key = DEVICE_KEY + me
        val ids: MutableSet<Long> = Collections.synchronizedSet(LinkedHashSet())
        if (store.exists(key)) {
            for (part in store.getString(key, "").split(',')) part.trim().toLongOrNull()?.let { ids.add(it) }
        } else {
            val favorites = section ?: return null
            for (entry in entries(favorites)) if (entry.type != CATEGORY) ids.add(entry.channelId)
            store.setString(key, ids.joinToString(","))
            logger.info("Favorites kept on this device from now on, starting with the account's ${ids.size}")
        }
        deviceList = me to ids
        return ids
    }

    /** Favorites or unfavorites [channelIds]. [done] gets an error message, or null, on the main thread. */
    fun set(channelIds: Collection<Long>, favorite: Boolean, done: (String?) -> Unit) {
        val store = device
        if (store != null) {
            val ids = deviceIds(store)
            val error = if (ids == null) {
                "your favorites haven't loaded yet"
            } else {
                synchronized(ids) {
                    if (favorite) ids.addAll(channelIds) else ids.removeAll(channelIds.toSet())
                    store.setString(DEVICE_KEY + deviceList!!.first, ids.joinToString(","))
                }
                null
            }
            Utils.mainThread.post {
                onChange?.invoke()
                done(error)
            }
            return
        }
        for (id in channelIds) pending[id] = favorite
        Utils.mainThread.post { onChange?.invoke() }
        Utils.threadPool.execute {
            val error = try {
                save(channelIds.toSet(), favorite)
                null
            } catch (e: Throwable) {
                logger.warn("Couldn't save your favorite channels: ${e.message}")
                // Still refused with only reachable channels left: Discord's limit of 3 favorites without Nitro.
                if (e is ApiError && e.code == MISSING_ACCESS && favorite) {
                    "Discord refused it (without Nitro, it keeps only 3 favorites). To keep more on this phone, turn on " +
                        "Only on this device in Fixes → Favorite channels."
                } else {
                    e.message ?: e.javaClass.simpleName
                }
            }
            for (id in channelIds) pending.remove(id)
            Utils.mainThread.post {
                onChange?.invoke()
                done(error)
            }
        }
    }

    /**
     * Sends the favorites section with [ids] added or removed, on top of the current settings (once more if outdated).
     * Discord checks every favorite in it, and refuses the whole section (Missing Access) when one is a channel the
     * account can't see anymore, like one in a server it left: then those are left out and it's sent once more.
     */
    private fun save(ids: Set<Long>, favorite: Boolean) {
        var settings = request("GET", null)
        var attempt = 0
        var pruning = false
        while (true) {
            val root = ProtoMessage.read(settings)
            var current = root.child(FAVORITES) ?: ProtoMessage.EMPTY
            if (pruning) current = withoutUnreachable(current, ids)
            val updated = withFavorites(current, ids, favorite)
            val body = JSONObject()
                .put("settings", Base64.encodeToString(ProtoMessage.nested(FAVORITES, updated.toBytes()), Base64.NO_WRAP))
                .put("required_data_version", root.child(VERSIONS)?.number(DATA_VERSION) ?: 0L)
            val response = try {
                requestJson("PATCH", body)
            } catch (e: ApiError) {
                if (e.code != MISSING_ACCESS || pruning) throw e
                logger.info("Discord refused the favorites (Missing Access); leaving out channels this account can't see")
                pruning = true
                settings = request("GET", null)
                continue
            }
            settings = Base64.decode(response.getString("settings"), Base64.DEFAULT)
            // Changed on another device meanwhile: again on top of that, once.
            if (!response.optBoolean("out_of_date") || attempt++ > 0) break
            settings = request("GET", null)
        }
        section = ProtoMessage.read(settings).child(FAVORITES) ?: ProtoMessage.EMPTY
    }

    /** [favorites] with entries for [ids] added (at the end, as channels) or removed; everything else kept. */
    private fun withFavorites(favorites: ProtoMessage, ids: Set<Long>, favorite: Boolean): ProtoMessage {
        val kept = ArrayList<Entry>()
        var last = -1
        for (entry in entries(favorites)) {
            if (entry.channelId in ids && entry.type != CATEGORY) continue
            kept.add(entry)
            if (entry.position > last) last = entry.position
        }
        val out = java.io.ByteArrayOutputStream()
        for (entry in kept) out.write(ProtoMessage.nested(1, entry.whole.toBytes()))
        if (favorite) {
            for (id in ids) {
                last++
                val value = joined(ProtoMessage.varint(2, CHANNEL.toLong()), ProtoMessage.varint(3, last.toLong()))
                out.write(ProtoMessage.nested(1, joined(ProtoMessage.fixed64(1, id), ProtoMessage.nested(2, value))))
            }
        }
        return favorites.replacing(1, out.toByteArray())
    }

    /**
     * [favorites] without the channels Discord 126.21 doesn't know: ones in servers the account left, deleted ones,
     * or hidden from it. Categories of favorites aren't channels and are kept, and so are [keep] (being changed now).
     */
    private fun withoutUnreachable(favorites: ProtoMessage, keep: Set<Long>): ProtoMessage {
        val channels = StoreStream.getChannels()
        val out = java.io.ByteArrayOutputStream()
        val dropped = ArrayList<Long>()
        for (entry in entries(favorites)) {
            if (entry.type != CATEGORY && entry.channelId !in keep && channels.getChannel(entry.channelId) == null) {
                dropped.add(entry.channelId)
                continue
            }
            out.write(ProtoMessage.nested(1, entry.whole.toBytes()))
        }
        if (dropped.isNotEmpty()) logger.info("Left out favorites that can't be opened: " + dropped.joinToString(", "))
        return favorites.replacing(1, out.toByteArray())
    }

    /** Encoded fields one after another (ByteArray's + is a stdlib function Discord's copy may lack). */
    private fun joined(vararg parts: ByteArray): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        for (part in parts) out.write(part)
        return out.toByteArray()
    }

    // endregion

    private fun request(method: String, body: JSONObject?): ByteArray =
        Base64.decode(requestJson(method, body).getString("settings"), Base64.DEFAULT)

    private fun requestJson(method: String, body: JSONObject?): JSONObject {
        val request = Http.Request.newDiscordRNRequest(ROUTE, method)
        try {
            request.setRequestTimeout(15_000)
            request.setHeader("Content-Type", "application/json")
            if (body == null) request.execute() else request.executeWithBody(body.toString())
            val status = request.conn.responseCode
            val stream = if (status / 100 == 2) request.conn.inputStream else request.conn.errorStream
            val text = stream?.let { IOUtils.readAsText(it) } ?: ""
            if (status / 100 != 2) {
                var code = 0
                val message = try {
                    val json = JSONObject(text)
                    code = json.optInt("code")
                    json.optString("message")
                } catch (_: Exception) {
                    ""
                }
                throw ApiError(if (message.isNotEmpty()) message else "Discord answered $status", code)
            }
            return JSONObject(text)
        } finally {
            request.close()
        }
    }

    private class Payload(
        @SerializedName("type") val type: Int = 0,
        @SerializedName("proto") val proto: String? = null,
    )

    private class SettingsUpdate(
        @SerializedName("settings") val settings: Payload? = null,
        @SerializedName("partial") val partial: Boolean = false,
    )

    private const val ROUTE = "/users/@me/settings-proto/1"
    private const val PRELOADED = 1
    private const val VERSIONS = 1
    private const val DATA_VERSION = 3
    private const val FAVORITES = 15

    /** Fixes' setting with an account's favorites on this device (comma-separated channel ids), plus its user id. */
    private const val DEVICE_KEY = "favoritesOnDevice_"
    private const val LOAD_TRIES = 5

    /** Discord's error code for a channel the account can't see. */
    private const val MISSING_ACCESS = 50001

    /** FavoriteChannelType: a real channel, or a category of favorites. */
    private const val CHANNEL = 1
    private const val CATEGORY = 2
}

/** A refused request, with Discord's error code (0 when it gave none). */
internal class ApiError(message: String, val code: Int) : IllegalStateException(message)
