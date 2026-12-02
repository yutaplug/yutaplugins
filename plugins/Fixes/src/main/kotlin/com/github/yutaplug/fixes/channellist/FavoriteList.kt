package com.github.yutaplug.fixes.channellist

import android.util.Base64
import com.aliucord.Http
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.api.GatewayAPI
import com.aliucord.utils.IOUtils
import com.discord.stores.StoreStream
import com.github.yutaplug.fixes.ProtoMessage
import com.aliucord.utils.SerializedName
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Favorite channels as desktop Discord keeps them: the `favorites` section (15) of your account's settings
 * (`PreloadedUserSettings`, `/users/@me/settings-proto/1`), which its Favorites server shows. They're separate from
 * pins (the FAVORITED flag of a channel's notification settings, see [ChannelListParts]).
 *
 * Discord 126.21 doesn't know this section, so it's read here when the fix starts and kept up to date from the
 * gateway's USER_SETTINGS_PROTO_UPDATE (changes from other devices). Saving sends the whole section, every entry and
 * field kept as Discord wrote it (categories, nicknames, the thread options), with only the favorite added or removed.
 */
internal object FavoriteList {
    private val logger = Logger("Fixes/Favorites")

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
        pending[channelId]?.let { return it }
        val favorites = section ?: return false
        for (entry in entries(favorites)) if (entry.channelId == channelId && entry.type != CATEGORY) return true
        return false
    }

    /** Every favorite server channel, by server (DMs and categories of favorites aren't listed). */
    fun byGuild(): Map<Long, Set<Long>> {
        val ids = HashSet<Long>()
        section?.let { favorites -> for (entry in entries(favorites)) if (entry.type != CATEGORY) ids.add(entry.channelId) }
        for ((id, wanted) in pending) if (wanted) ids.add(id) else ids.remove(id)
        val channels = StoreStream.getChannels()
        val found = HashMap<Long, MutableSet<Long>>()
        for (id in ids) {
            val guildId = channels.getChannel(id)?.i() ?: continue
            if (guildId != 0L) found.getOrPut(guildId) { HashSet() }.add(id)
        }
        return found
    }

    // endregion

    // region saving

    /** Favorites or unfavorites [channelIds]. [done] gets an error message, or null, on the main thread. */
    fun set(channelIds: Collection<Long>, favorite: Boolean, done: (String?) -> Unit) {
        for (id in channelIds) pending[id] = favorite
        Utils.mainThread.post { onChange?.invoke() }
        Utils.threadPool.execute {
            val error = try {
                save(channelIds.toSet(), favorite)
                null
            } catch (e: Throwable) {
                logger.warn("Couldn't save your favorite channels: ${e.message}")
                e.message ?: e.javaClass.simpleName
            }
            for (id in channelIds) pending.remove(id)
            Utils.mainThread.post {
                onChange?.invoke()
                done(error)
            }
        }
    }

    /** Sends the favorites section with [ids] added or removed, on top of the current settings (once more if outdated). */
    private fun save(ids: Set<Long>, favorite: Boolean) {
        var settings = request("GET", null)
        var attempt = 0
        while (true) {
            val root = ProtoMessage.read(settings)
            val updated = withFavorites(root.child(FAVORITES) ?: ProtoMessage.EMPTY, ids, favorite)
            val body = JSONObject()
                .put("settings", Base64.encodeToString(ProtoMessage.nested(FAVORITES, updated.toBytes()), Base64.NO_WRAP))
                .put("required_data_version", root.child(VERSIONS)?.number(DATA_VERSION) ?: 0L)
            val response = requestJson("PATCH", body)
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
                val message = try {
                    JSONObject(text).optString("message")
                } catch (_: Exception) {
                    ""
                }
                throw IllegalStateException(if (message.isNotEmpty()) message else "Discord answered $status")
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
    private const val LOAD_TRIES = 5

    /** FavoriteChannelType: a real channel, or a category of favorites. */
    private const val CHANNEL = 1
    private const val CATEGORY = 2
}
