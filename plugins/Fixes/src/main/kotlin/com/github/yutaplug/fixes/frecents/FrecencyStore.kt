package com.github.yutaplug.fixes.frecents

import android.util.Base64
import com.aliucord.Http
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.api.GatewayAPI
import com.aliucord.utils.IOUtils
import com.aliucord.utils.SerializedName
import com.github.yutaplug.fixes.ProtoMessage
import org.json.JSONObject
import rx.subjects.BehaviorSubject
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/** A favorite GIF: [url] is what's sent to the chat (the map's key), [src] the media itself. */
internal class FavoriteGif(
    val url: String,
    val src: String,
    val video: Boolean,
    val width: Int,
    val height: Int,
    val order: Long,
)

/** What the pickers show, read from the frecency settings once per change. */
internal class FrecencyView(
    /** Favorite emojis in Discord's order: custom ones by id, unicode ones by name. */
    val favoriteEmojis: List<String>,
    /** Most used emojis first, keyed like [favoriteEmojis]. */
    val recentEmojis: List<String>,
    /** Most used stickers first. */
    val recentStickers: List<Long>,
    /** Newest favorite first. */
    val favoriteGifs: List<FavoriteGif>,
    /**
     * Most used app commands first, as Discord keys them: the command's id, then its subcommand's name after a NUL
     * when it is one, then `:` and the server's id for a server's own command.
     */
    val recentCommands: List<String> = emptyList(),
    /** Most used apps first (activities started, apps opened from the app launcher), by id. */
    val recentApps: List<Long> = emptyList(),
    /** Favorite stickers' ids in Discord's order. */
    val favoriteStickers: List<Long> = emptyList(),
)

/**
 * Your account's frecency settings (`FrecencyUserSettings`, `/users/@me/settings-proto/2`), which newer Discord keeps
 * favorite emojis, GIFs and stickers and the most used emojis and stickers in. 126.21 only knows its own local lists.
 *
 * Read when the fix starts and on each READY, then kept up to date from USER_SETTINGS_PROTO_UPDATE. Changes made here
 * are shown at once and sent in batches: favorites after a moment, uses after half a minute (Discord rate limits this
 * route heavily and asks clients to batch). Each save reads the settings again and sends only the sections it
 * changed, every unknown field kept, so nothing another device wrote is lost.
 */
internal object FrecencyStore {
    private val logger = Logger("Fixes/Frecents")

    /** The settings as last read, with the edits not saved yet applied. Null until loaded. */
    @Volatile private var settings: ProtoMessage? = null

    /** The settings as Discord last sent them, without unsaved edits. */
    @Volatile private var saved: ProtoMessage? = null

    @Volatile var view: FrecencyView? = null
        private set

    /** Ticks on every change of [view], for Discord's observables to combine with. */
    val changes: BehaviorSubject<Long> = BehaviorSubject.l0(0L)
    private var tick = 0L

    /** Called on the main thread after [view] changes. */
    private val listeners = ArrayList<() -> Unit>()

    /** One section edit, not saved yet. */
    private class Edit(val section: Int, val change: (ProtoMessage) -> ProtoMessage)

    private val pending = ArrayList<Edit>()

    private var worker: ScheduledExecutorService? = null
    private var flushAt = 0L
    private var flushTask: ScheduledFuture<*>? = null

    @Volatile private var running = false
    private var listening = false

    /** The fixes using the store (Frecents, the app launcher): it runs while any of them does. */
    private val owners = HashSet<String>()

    fun start(owner: String) {
        synchronized(this) {
            val first = owners.isEmpty()
            owners.add(owner)
            if (!first) return
            running = true
            if (worker == null) worker = Executors.newSingleThreadScheduledExecutor()
        }
        if (!listening) {
            listening = true
            GatewayAPI.onEvent("USER_SETTINGS_PROTO_UPDATE", ProtoUpdate::class.java) { onUpdate(it) }
            // Logging in again or switching accounts: the settings are another account's, or stale.
            GatewayAPI.onEvent("READY", Ready::class.java) { if (running) background { reload() } }
        }
        background { reload() }
    }

    fun stop(owner: String) {
        val last: ScheduledExecutorService?
        synchronized(this) {
            if (!owners.remove(owner) || owners.isNotEmpty()) return
            running = false
            flushTask?.cancel(false)
            flushTask = null
            last = worker
            worker = null
        }
        // Uses and favorites changed just before: still sent, then the thread ends.
        last?.execute { flush() }
        last?.shutdown()
        settings = null
        saved = null
        view = null
        publish()
    }

    fun addListener(listener: () -> Unit) {
        synchronized(listeners) { listeners.add(listener) }
    }

    fun removeListener(listener: () -> Unit) {
        synchronized(listeners) { listeners.remove(listener) }
    }

    private fun background(task: () -> Unit) {
        synchronized(this) { worker }?.execute {
            try {
                task()
            } catch (e: Throwable) {
                logger.error("Frecency settings task failed", e)
            }
        }
    }

    // region reading

    /** Reads the settings, trying again a few times: at startup Discord may not be logged in yet (401). */
    private fun reload() {
        var attempt = 0
        while (running) {
            try {
                accept(ProtoMessage.read(request("GET", null)))
                // Once per load, so a log shows whether they loaded and what came (the GIF picker's Favorites
                // category only shows with at least one favorite GIF).
                view?.let {
                    logger.info(
                        "Loaded your favorites and recents: ${it.favoriteGifs.size} favorite GIFs, " +
                            "${it.favoriteEmojis.size} favorite emojis, ${it.recentEmojis.size} recent emojis, " +
                            "${it.recentStickers.size} recent stickers, ${it.favoriteStickers.size} favorite stickers",
                    )
                    // Favorites the picker can't draw (its preview is a video, not a picture) show as blank tiles.
                    var reported = 0
                    for (gif in it.favoriteGifs) {
                        if (reported >= 5) break
                        val preview = GifMedia.previewOf(gif)
                        val path = preview.substringBefore('?').lowercase(java.util.Locale.ROOT)
                        if (path.endsWith(".gif") || path.endsWith(".png") || path.endsWith(".webp") || path.endsWith(".jpg")) continue
                        logger.warn("A favorite GIF has no picture to show: page ${gif.url}, file ${gif.src}, preview $preview")
                        reported++
                    }
                }
                return
            } catch (e: Throwable) {
                if (++attempt >= LOAD_TRIES) {
                    logger.warn("Couldn't load your favorites and recents: ${e.message}")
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

    private fun onUpdate(update: ProtoUpdate) {
        if (!running) return
        val payload = update.settings ?: return
        if (payload.type != FRECENCY || payload.proto == null) return
        try {
            val incoming = ProtoMessage.read(Base64.decode(payload.proto, Base64.DEFAULT))
            val base = saved
            if (!update.partial || base == null) {
                if (update.partial) return // Nothing to merge into yet; the load gets everything.
                accept(incoming)
                return
            }
            // A partial update only has the sections that changed.
            var merged: ProtoMessage = base
            var section = 1
            while (section <= LAST_SECTION) {
                val child = incoming.child(section)
                if (child != null) merged = merged.replacing(section, ProtoMessage.nested(section, child.toBytes()))
                section++
            }
            accept(merged)
        } catch (e: Throwable) {
            logger.warn("Couldn't read a frecency settings update: $e")
        }
    }

    /** New settings from Discord: shown with the edits that aren't saved yet on top. */
    private fun accept(fresh: ProtoMessage) {
        if (!running) return // The last save after stop: nothing is shown anymore.
        saved = fresh
        var shown = fresh
        synchronized(pending) { for (edit in pending) shown = applied(shown, edit) }
        settings = shown
        view = read(shown)
        publish()
    }

    /** Tells everything showing favorites to draw them again (a picture for one became ready). */
    fun refresh() {
        if (running) publish()
    }

    private fun publish() {
        synchronized(changes) { changes.onNext(++tick) }
        Utils.mainThread.post {
            val each = synchronized(listeners) { ArrayList(listeners) }
            for (listener in each) {
                try {
                    listener()
                } catch (e: Throwable) {
                    logger.error("Frecency listener failed", e)
                }
            }
        }
    }

    private fun read(root: ProtoMessage): FrecencyView {
        val now = System.currentTimeMillis()
        val favoriteEmojis = root.child(FAVORITE_EMOJIS)?.texts(1) ?: emptyList()

        val emojiScores = ArrayList<Pair<String, Long>>()
        root.child(EMOJI_FRECENCY)?.let { section ->
            for (entry in section.children(1)) {
                val key = entry.text(1) ?: continue
                emojiScores.add(key to scoreOf(entry.child(2) ?: ProtoMessage.EMPTY, now))
            }
        }
        val stickerScores = ArrayList<Pair<Long, Long>>()
        root.child(STICKER_FRECENCY)?.let { section ->
            for (entry in section.children(1)) {
                val id = entry.fixed64(1) ?: continue
                stickerScores.add(id to scoreOf(entry.child(2) ?: ProtoMessage.EMPTY, now))
            }
        }
        val gifs = ArrayList<FavoriteGif>()
        root.child(FAVORITE_GIFS)?.let { section ->
            for (entry in section.children(1)) {
                val url = entry.text(1) ?: continue
                val value = entry.child(2) ?: ProtoMessage.EMPTY
                val src = value.text(2) ?: url
                gifs.add(
                    FavoriteGif(
                        url,
                        src,
                        value.number(1) == GIF_VIDEO,
                        (value.number(3) ?: 0L).toInt(),
                        (value.number(4) ?: 0L).toInt(),
                        value.number(5) ?: 0L,
                    ),
                )
            }
        }
        val commandScores = scoresByText(root.child(COMMAND_FRECENCY), now)
        val appScores = ArrayList<Pair<Long, Long>>()
        for ((key, score) in scoresByText(root.child(APP_FRECENCY), now)) {
            appScores.add((key.toLongOrNull() ?: continue) to score)
        }
        emojiScores.sortWith(Comparator { a, b -> b.second.compareTo(a.second) })
        stickerScores.sortWith(Comparator { a, b -> b.second.compareTo(a.second) })
        gifs.sortWith(Comparator { a, b -> b.order.compareTo(a.order) })
        // A GIF saved twice under different links (before 1.2.9 the star could add it again) is listed once, newest.
        val seen = HashSet<String>()
        val iterator = gifs.iterator()
        while (iterator.hasNext()) {
            val gif = iterator.next()
            // A missing link names nothing (as "" it made every GIF without one a repeat of the first).
            val byPage = if (gif.url.isEmpty()) null else GifMedia.identity(gif.url)
            val byFile = if (gif.src.isEmpty()) null else GifMedia.identity(gif.src)
            val repeated = (byPage != null && seen.contains(byPage)) || (byFile != null && seen.contains(byFile))
            byPage?.let { seen.add(it) }
            byFile?.let { seen.add(it) }
            if (repeated) iterator.remove()
        }
        return FrecencyView(
            favoriteEmojis,
            firstKeys(emojiScores, MAX_RECENT_EMOJIS),
            firstKeys(stickerScores, MAX_RECENT_STICKERS),
            gifs,
            firstKeys(commandScores, MAX_RECENT_COMMANDS),
            firstKeys(appScores, MAX_RECENT_APPS),
            root.child(FAVORITE_STICKERS)?.fixed64s(1)?.distinct() ?: emptyList(),
        )
    }

    /** A map section keyed by text ([section]'s field 1 entries), each key with its score, highest first. */
    private fun scoresByText(section: ProtoMessage?, now: Long): List<Pair<String, Long>> {
        val out = ArrayList<Pair<String, Long>>()
        if (section == null) return out
        for (entry in section.children(1)) {
            val key = entry.text(1) ?: continue
            out.add(key to scoreOf(entry.child(2) ?: ProtoMessage.EMPTY, now))
        }
        out.sortWith(Comparator { a, b -> b.second.compareTo(a.second) })
        return out
    }

    private fun <K> firstKeys(scores: List<Pair<K, Long>>, max: Int): List<K> {
        val out = ArrayList<K>()
        for (pair in scores) {
            if (out.size >= max) break
            out.add(pair.first)
        }
        return out
    }

    /**
     * How much an item was used lately, the way Discord's clients rank frecency: each of its recent uses counts by
     * age (100 in the last 3 days, then 70, 50, 30 and 10, nothing after 80 days), averaged and scaled by its total.
     */
    private fun scoreOf(item: ProtoMessage, now: Long): Long {
        val uses = item.numbers(2)
        val total = item.number(1) ?: uses.size.toLong()
        if (uses.isEmpty()) return 0L
        var sum = 0L
        for (time in uses) {
            val days = (now - time) / DAY_MS
            sum += when {
                days <= 3 -> 100
                days <= 15 -> 70
                days <= 30 -> 50
                days <= 45 -> 30
                days <= 80 -> 10
                else -> 0
            }
        }
        return Math.ceil(total.toDouble() * sum / uses.size).toLong()
    }

    // endregion

    // region changing

    /**
     * The most favorite emojis Discord's own clients let an account have. (It was 100 here until 1.2.50, from an error
     * about `emojis` that fits the recents' list of that name: see [RecentUses].)
     */
    const val MAX_FAVORITE_EMOJIS = 250

    /** Whether [key] can be made a favorite emoji: it already is one, or there's room for another. */
    fun canAddFavoriteEmoji(key: String): Boolean {
        val favorites = view?.favoriteEmojis ?: return true
        return favorites.size < MAX_FAVORITE_EMOJIS || key in favorites
    }

    /**
     * Adds or removes a favorite emoji ([key]: a custom emoji's id or a unicode emoji's name). An addition past
     * [MAX_FAVORITE_EMOJIS] is left out, also when it's applied again on top of newer settings.
     */
    fun setFavoriteEmoji(key: String, favorite: Boolean) {
        edit(FAVORITE_EMOJIS, FAVORITE_DELAY_MS) { section ->
            val keys = ArrayList(section.texts(1))
            val had = keys.remove(key)
            if (favorite && !had && keys.size >= MAX_FAVORITE_EMOJIS) return@edit section
            if (favorite) keys.add(key)
            if (!had && !favorite) return@edit section
            val out = ByteArrayOutputStream()
            for (each in keys) out.write(ProtoMessage.text(1, each))
            section.replacing(1, out.toByteArray())
        }
    }

    /** The most favorite stickers Discord's own clients let an account have. */
    const val MAX_FAVORITE_STICKERS = 250

    fun isFavoriteSticker(id: Long): Boolean = view?.favoriteStickers?.contains(id) == true

    fun canAddFavoriteSticker(): Boolean = (view?.favoriteStickers?.size ?: 0) < MAX_FAVORITE_STICKERS

    /** Adds a favorite sticker at the end, like Discord's own clients, or removes it. */
    fun setFavoriteSticker(id: Long, favorite: Boolean) {
        edit(FAVORITE_STICKERS, FAVORITE_DELAY_MS) { section ->
            val ids = ArrayList(section.fixed64s(1))
            if (favorite) {
                if (ids.contains(id) || ids.size >= MAX_FAVORITE_STICKERS) return@edit section
                ids.add(id)
            } else {
                ids.removeAll(listOf(id))
            }
            section.replacing(1, ProtoMessage.packedFixed64(1, ids))
        }
    }

    /** Whether [wanted] is a favorite already, under any of the links clients save one GIF with. */
    fun isFavoriteGif(wanted: FavoriteGif): Boolean {
        val gifs = view?.favoriteGifs ?: return false
        for (gif in gifs) if (GifMedia.sameGif(gif.url, gif.src, wanted)) return true
        return false
    }

    /** Adds [gif] as the newest favorite, or removes it. */
    fun setFavoriteGif(gif: FavoriteGif, favorite: Boolean) {
        edit(FAVORITE_GIFS, FAVORITE_DELAY_MS) { section ->
            val out = ByteArrayOutputStream()
            var last = 0L
            for (entry in section.children(1)) {
                val order = entry.child(2)?.number(5) ?: 0L
                if (order > last) last = order
                // The same GIF under another link is replaced too, so starring never makes a second copy and
                // unstarring removes the one that was there.
                val entryUrl = entry.text(1)
                if (entryUrl != null && GifMedia.sameGif(entryUrl, entry.child(2)?.text(2), gif)) continue
                out.write(ProtoMessage.nested(1, entry.toBytes()))
            }
            if (favorite) {
                val value = joined(
                    ProtoMessage.varint(1, if (gif.video) GIF_VIDEO else GIF_IMAGE),
                    ProtoMessage.text(2, gif.src),
                    ProtoMessage.varint(3, gif.width.toLong()),
                    ProtoMessage.varint(4, gif.height.toLong()),
                    ProtoMessage.varint(5, last + 1),
                )
                out.write(ProtoMessage.nested(1, joined(ProtoMessage.text(1, gif.url), ProtoMessage.nested(2, value))))
            }
            section.replacing(1, out.toByteArray())
        }
    }

    fun emojiUsed(key: String) {
        val now = System.currentTimeMillis()
        edit(EMOJI_FRECENCY, USE_DELAY_MS) { section ->
            usedIn(section, { it.text(1) == key }, ProtoMessage.text(1, key), now, KEPT_ITEMS)
        }
    }

    /** An app command was sent ([key] as in [FrecencyView.recentCommands]). */
    fun commandUsed(key: String) {
        val now = System.currentTimeMillis()
        edit(COMMAND_FRECENCY, USE_DELAY_MS) { section ->
            usedIn(section, { it.text(1) == key }, ProtoMessage.text(1, key), now, KEPT_COMMANDS)
        }
    }

    /** An app was used: an activity started or joined. */
    fun appUsed(id: Long) {
        val key = id.toString()
        val now = System.currentTimeMillis()
        edit(APP_FRECENCY, USE_DELAY_MS) { section ->
            usedIn(section, { it.text(1) == key }, ProtoMessage.text(1, key), now, KEPT_ITEMS)
        }
    }

    fun stickerUsed(id: Long) {
        val now = System.currentTimeMillis()
        edit(STICKER_FRECENCY, USE_DELAY_MS) { section ->
            usedIn(section, { it.fixed64(1) == id }, ProtoMessage.fixed64(1, id), now, KEPT_ITEMS)
        }
    }

    /**
     * [section] (a map of frecency items) with one more use of the entry [isIt] picks, made if it's not there. It
     * keeps the [max] entries used last, this one included.
     */
    private fun usedIn(
        section: ProtoMessage,
        isIt: (ProtoMessage) -> Boolean,
        key: ByteArray,
        now: Long,
        max: Int,
    ): ProtoMessage {
        var item: ProtoMessage = ProtoMessage.EMPTY
        val others = ArrayList<ProtoMessage>()
        for (entry in section.children(1)) {
            if (isIt(entry)) item = entry.child(2) ?: ProtoMessage.EMPTY else others.add(entry)
        }
        val out = ByteArrayOutputStream()
        for (entry in RecentUses.newest(others, max - 1)) out.write(ProtoMessage.nested(1, entry.toBytes()))
        val uses = ArrayList(item.numbers(2))
        uses.add(now)
        while (uses.size > KEPT_USES) uses.removeAt(0)
        var updated = item
            .replacing(1, ProtoMessage.varint(1, (item.number(1) ?: 0L) + 1))
            .replacing(2, ProtoMessage.packed(2, uses))
        updated = updated.replacing(3, ProtoMessage.varint(3, scoreOf(updated, now)))
        out.write(ProtoMessage.nested(1, joined(key, ProtoMessage.nested(2, updated.toBytes()))))
        return section.replacing(1, out.toByteArray())
    }

    /** Queues an edit of [section], shows it right away, and saves within [delayMs]. */
    private fun edit(section: Int, delayMs: Long, change: (ProtoMessage) -> ProtoMessage) {
        if (!running) return
        val edit = Edit(section, change)
        synchronized(pending) { pending.add(edit) }
        settings?.let { current ->
            try {
                val shown = applied(current, edit)
                settings = shown
                view = read(shown)
                publish()
            } catch (e: Throwable) {
                logger.warn("Couldn't apply a frecency change: $e")
            }
        }
        synchronized(this) {
            val pool = worker ?: return
            val due = System.currentTimeMillis() + delayMs
            if (flushTask != null && flushAt <= due) return
            flushTask?.cancel(false)
            flushAt = due
            flushTask = pool.schedule({
                synchronized(this) { flushTask = null }
                flush()
            }, delayMs, TimeUnit.MILLISECONDS)
        }
    }

    private fun applied(root: ProtoMessage, edit: Edit): ProtoMessage {
        val section = root.child(edit.section) ?: ProtoMessage.EMPTY
        return root.replacing(edit.section, ProtoMessage.nested(edit.section, edit.change(section).toBytes()))
    }

    /** Sends the queued edits on top of the current settings (once more if they changed meanwhile). */
    private fun flush() {
        val edits = synchronized(pending) { ArrayList(pending) }
        if (edits.isEmpty()) return
        try {
            var attempt = 0
            while (true) {
                val fresh = ProtoMessage.read(request("GET", null))
                var updated = fresh
                val sections = LinkedHashSet<Int>()
                for (edit in edits) {
                    updated = applied(updated, edit)
                    sections.add(edit.section)
                }
                val body = ByteArrayOutputStream()
                for (section in sections) {
                    body.write(ProtoMessage.nested(section, (updated.child(section) ?: ProtoMessage.EMPTY).toBytes()))
                }
                val json = JSONObject()
                    .put("settings", Base64.encodeToString(body.toByteArray(), Base64.NO_WRAP))
                    .put("required_data_version", fresh.child(VERSIONS)?.number(DATA_VERSION) ?: 0L)
                val response = requestJson("PATCH", json)
                if (response.optBoolean("out_of_date") && attempt++ == 0) continue
                synchronized(pending) { for (edit in edits) pending.remove(edit) }
                accept(ProtoMessage.read(Base64.decode(response.getString("settings"), Base64.DEFAULT)))
                return
            }
        } catch (e: Throwable) {
            // Dropped, so a refused change isn't sent again forever; what Discord has is shown again.
            logger.warn("Couldn't save your favorites and recents: ${e.message}")
            synchronized(pending) { for (edit in edits) pending.remove(edit) }
            saved?.let { accept(it) }
        }
    }

    // endregion

    private fun joined(vararg parts: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        for (part in parts) out.write(part)
        return out.toByteArray()
    }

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

    private class ProtoPayload(
        @SerializedName("type") val type: Int = 0,
        @SerializedName("proto") val proto: String? = null,
    )

    private class ProtoUpdate(
        @SerializedName("settings") val settings: ProtoPayload? = null,
        @SerializedName("partial") val partial: Boolean = false,
    )

    private class Ready

    private const val ROUTE = "/users/@me/settings-proto/2"
    private const val FRECENCY = 2
    private const val LOAD_TRIES = 5

    // FrecencyUserSettings' sections (discord-protos).
    private const val VERSIONS = 1
    private const val DATA_VERSION = 3
    private const val FAVORITE_GIFS = 2
    private const val FAVORITE_STICKERS = 3
    private const val STICKER_FRECENCY = 4
    private const val FAVORITE_EMOJIS = 5
    private const val EMOJI_FRECENCY = 6
    private const val COMMAND_FRECENCY = 7
    private const val APP_FRECENCY = 9
    private const val LAST_SECTION = 14

    private const val GIF_IMAGE = 1L
    private const val GIF_VIDEO = 2L

    private const val FAVORITE_DELAY_MS = 1_500L
    private const val USE_DELAY_MS = 30_000L
    private const val KEPT_USES = 10

    // How many used items Discord's own clients save: emojis, stickers and apps, and commands.
    private const val KEPT_ITEMS = 100
    private const val KEPT_COMMANDS = 500
    private const val MAX_RECENT_EMOJIS = 40
    private const val MAX_RECENT_STICKERS = 20
    private const val MAX_RECENT_COMMANDS = 30
    private const val MAX_RECENT_APPS = 20
    private const val DAY_MS = 86_400_000L
}
