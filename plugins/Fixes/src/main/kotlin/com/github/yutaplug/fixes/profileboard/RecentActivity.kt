package com.github.yutaplug.fixes.profileboard

import com.aliucord.Http
import com.aliucord.Logger
import com.aliucord.Utils
import org.json.JSONArray
import org.json.JSONObject

/** Something someone did lately. [gameId] is the app it was in, or 0; [isGame] when that's a game with a page. */
internal class RecentEntry(
    val gameId: Long,
    val isGame: Boolean,
    /** Null for the app's own name and picture. */
    val name: String?,
    val picture: String?,
    val subtitle: String?,
    /** What's said about it: when it was first, then a streak and such. */
    val notes: List<RecentNote>,
)

/** One of an entry's notes. [icon] is one of Fixes' own drawables. A [wide] one has a line to itself. */
internal class RecentNote(val icon: String, val text: String, val wide: Boolean = false)

/**
 * What people played, watched and listened to lately, which newer Discord shows on their profile. It isn't part of the
 * profile: like in the web client it's asked for when one opens (`GET /content-inventory/users/{id}/outbox`, which
 * docs.discord.food doesn't have; it does have what an entry is made of). Discord leaves out what someone doesn't share.
 * The lists are kept, bounded, and only used on the main thread.
 */
internal object RecentActivity {
    private class Known(val entries: List<RecentEntry>, val at: Long)

    private val logger = Logger("Fixes/ProfileBoard")

    private val known = object : LinkedHashMap<Long, Known>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Known>?) = size > MAX_PEOPLE
    }
    private val asking = HashSet<Long>()

    /** Told (main thread) with the user whose list just arrived. */
    var onLoaded: ((Long) -> Unit)? = null

    /** Null while unknown. */
    fun of(userId: Long): List<RecentEntry>? = known[userId]?.entries

    /** Asks for [userId]'s list, unless that was done lately. */
    fun want(userId: Long) {
        val before = known[userId]
        if (before != null && System.currentTimeMillis() - before.at < FRESH_MS || !asking.add(userId)) return
        Utils.threadPool.execute {
            val loaded = try {
                load(userId)
            } catch (e: Throwable) {
                logger.warn("Couldn't load someone's recent activity: ${e.message}")
                null
            }
            Utils.mainThread.post {
                // Turned off in the meantime.
                if (!asking.remove(userId)) return@post
                // One that failed isn't asked for again right away either.
                known[userId] = Known(loaded ?: before?.entries ?: emptyList(), System.currentTimeMillis())
                if (loaded != null) onLoaded?.invoke(userId)
            }
        }
    }

    fun clear() {
        known.clear()
        asking.clear()
        onLoaded = null
    }

    private fun load(userId: Long): List<RecentEntry> {
        val text = Http.Request.newDiscordRNRequest("/content-inventory/users/$userId/outbox", "GET").use { request ->
            request.setRequestTimeout(15_000)
            val response = request.execute()
            if (!response.ok()) throw IllegalStateException("HTTP ${response.statusCode}")
            response.text()
        }
        val list = JSONObject(text).optJSONArray("entries") ?: return emptyList()
        val now = System.currentTimeMillis()
        val found = ArrayList<RecentEntry>()
        var i = 0
        while (i < list.length()) {
            val entry = list.optJSONObject(i++) ?: continue
            try {
                read(entry, now)?.let { found.add(it) }
            } catch (e: Exception) {
                logger.warn("Couldn't read an activity: $e")
            }
        }
        return found
    }

    private fun read(entry: JSONObject, now: Long): RecentEntry? {
        val traits = Traits(entry.optJSONArray("traits"))
        // Still going on: that's in the profile's own activity.
        if (traits.of(LIVE)?.optBoolean("is_live") == true && !isOver(entry, now)) return null
        val extra = entry.optJSONObject("extra") ?: return null
        val app = extra.optString("application_id").toLongOrNull() ?: 0L
        val startedAt = timeOf(entry.optString("id").toLongOrNull() ?: return null)
        val ago = RecentTexts.ago(now - startedAt)
        return when (entry.optInt("content_type")) {
            PLAYED -> RecentEntry(app, app != 0L, text(extra, "game_name"), null, null, notes("new_icon_gamecontroller", ago, traits, app, startedAt, now))
            LAUNCHED -> RecentEntry(app, false, text(extra, "activity_name"), null, null, notes("new_icon_activities", ago, traits, app, startedAt, now))
            WATCHED -> RecentEntry(
                app,
                false,
                text(extra, "media_title"),
                asset(text(extra, "media_assets_large_image"), app),
                text(extra, "media_subtitle"),
                listOf(RecentNote("ic_activity_watching_24dp", ago)),
            )
            LISTENED -> {
                val media = extra.optJSONArray("entries")?.optJSONObject(0)?.optJSONObject("media") ?: return null
                val artists = ArrayList<String>()
                val list = media.optJSONArray("artists")
                var i = 0
                while (list != null && i < list.length()) list.optJSONObject(i++)?.let { text(it, "name") }?.let { artists.add(it) }
                RecentEntry(
                    0L,
                    false,
                    text(media, "title") ?: return null,
                    asset(text(media, "image_url"), 0L),
                    artists.joinToString(", ").takeIf { it.isNotEmpty() },
                    listOf(RecentNote("new_icon_music", ago)),
                )
            }
            else -> null
        }
    }

    /** In the web client's order, and with its rules for when each is worth showing. */
    private fun notes(icon: String, ago: String, traits: Traits, app: Long, startedAt: Long, now: Long): List<RecentNote> {
        val notes = ArrayList<RecentNote>()
        notes.add(RecentNote(icon, ago))
        if (app != 0L && now - timeOf(app) < 8 * RecentTexts.DAY) notes.add(RecentNote("new_icon_star", "New Release"))
        if (traits.of(FIRST_TIME)?.optBoolean("first_time") == true) notes.add(RecentNote("new_icon_userplus", "New Player"))
        val streak = traits.of(STREAK)?.optInt("streak_count_days") ?: 0
        // Discord's own app shows one of two days too, though the web client only starts at three.
        if (streak >= 2 && now - startedAt <= 2 * RecentTexts.DAY) notes.add(RecentNote("new_icon_flash", "${streak}x Streak"))
        if ((traits.of(TRENDING)?.optInt("trending") ?: 0) != 0) notes.add(RecentNote("new_icon_fire", "Trending"))
        traits.of(RETURNED)?.let { text(it, "resurrected_last_played") }?.let { RecentTexts.returning(it, now) }
            ?.let { notes.add(RecentNote("new_icon_retry", it, wide = true)) }
        if (traits.of(MARATHON)?.optBoolean("marathon") == true) {
            val hours = Math.round((traits.of(DURATION)?.optInt("duration_seconds") ?: 0) / 3600.0)
            if (hours > 0) notes.add(RecentNote("new_icon_timer", "${hours}h Marathon"))
        }
        return notes
    }

    private class Traits(private val list: JSONArray?) {
        fun of(type: Int): JSONObject? {
            var i = 0
            while (list != null && i < list.length()) list.optJSONObject(i++)?.let { if (it.optInt("type") == type) return it }
            return null
        }
    }

    private fun isOver(entry: JSONObject, now: Long): Boolean {
        val expires = text(entry, "expires_at")?.let { RecentTexts.timeIn(it) } ?: return false
        return expires < now
    }

    /** When a Discord id was made. */
    private fun timeOf(id: Long): Long = (id ushr 22) + 1420070400000L

    /** An activity's picture: a link, one that Discord passes on, one of Spotify's, or the app's own. */
    private fun asset(value: String?, app: Long): String? = when {
        value == null -> null
        value.startsWith("http") -> value
        value.startsWith("mp:") -> "https://media.discordapp.net/" + value.substring(3)
        value.startsWith("spotify:") -> "https://i.scdn.co/image/" + value.substring(8)
        app != 0L -> "https://cdn.discordapp.com/app-assets/$app/$value.png"
        else -> null
    }

    private fun text(json: JSONObject, field: String): String? =
        if (json.isNull(field)) null else json.optString(field).trim().takeIf { it.isNotEmpty() }

    private const val PLAYED = 1
    private const val WATCHED = 2
    private const val LISTENED = 5
    private const val LAUNCHED = 8

    private const val FIRST_TIME = 1
    private const val DURATION = 2
    private const val LIVE = 3
    private const val RETURNED = 5
    private const val MARATHON = 6
    private const val STREAK = 8
    private const val TRENDING = 9

    private const val MAX_PEOPLE = 30
    private const val FRESH_MS = 2 * 60_000L
}

/** The web client's short texts for how long ago something was. */
internal object RecentTexts {
    private const val MINUTE = 60_000L
    private const val HOUR = 60 * MINUTE
    const val DAY = 24 * HOUR

    fun ago(millis: Long): String {
        val time = Math.max(0L, millis)
        return when {
            time < MINUTE -> "${time / 1000}s ago"
            time < HOUR -> "${round(time, MINUTE)}m ago"
            time < 12 * HOUR -> "${round(time, HOUR)}h ago"
            time < 9 * DAY -> "${round(time, DAY)}d ago"
            time < 28 * DAY -> "${round(time, 7 * DAY)}w ago"
            else -> "${round(time, 30 * DAY)}mo ago"
        }
    }

    private fun round(time: Long, unit: Long) = Math.round(time.toDouble() / unit)

    /** For a game played again after a long time. Null when it can't be read. */
    fun returning(lastPlayed: String, now: Long): String? {
        val days = (now - (timeIn(lastPlayed) ?: return null)) / DAY
        val months = days / 30
        return when {
            months > 0 -> "Returning after " + if (months == 1L) "1 month" else "$months months"
            days > 0 -> "Returning after " + if (days == 1L) "1 day" else "$days days"
            else -> null
        }
    }

    /** The time in one of the API's dates, which are always in UTC. */
    fun timeIn(date: String): Long? {
        if (date.length < 19) return null
        val format = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.ROOT)
        format.timeZone = java.util.TimeZone.getTimeZone("UTC")
        return try {
            format.parse(date.substring(0, 19))?.time
        } catch (_: java.text.ParseException) {
            null
        }
    }
}
