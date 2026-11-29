package com.github.yutaplug.fixes.markdown

import android.net.Uri
import com.aliucord.Http
import org.json.JSONArray
import org.json.JSONObject
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.regex.Pattern

/** A picture or trailer in a game's profile. A trailer has a [video], and [backdrop] shows while its own still loads. */
internal class GameShot(
    val image: String,
    val clip: String? = null,
    val backdrop: String? = null,
    val pixelsWide: Int? = null,
    val pixelsHigh: Int? = null,
)

/** A store the game is sold on, by IGDB's website [category]. */
internal class GameStoreLink(val category: Int, val label: String, val url: String)

internal class GameScores(
    val criticScore: Int?,
    val criticTier: Int?,
    val criticUrl: String?,
    val steamShare: Double?,
    val steamReviews: Int?,
    val steamUrl: String?,
)

/** What newer Discord shows on a game's profile page. Only [name] (when known) is there while it loads. */
internal class GameDetails(
    val title: String? = null,
    val iconHash: String? = null,
    val coverImage: String? = null,
    val art: String? = null,
    val rank: Int? = null,
    val kinds: List<String> = emptyList(),
    val about: String? = null,
    val madeBy: List<String> = emptyList(),
    val publishedBy: List<String> = emptyList(),
    val released: String? = null,
    val runsOn: List<String> = emptyList(),
    val shots: List<GameShot> = emptyList(),
    val stores: List<GameStoreLink> = emptyList(),
    val sites: List<Pair<String, String>> = emptyList(),
    val scores: GameScores? = null,
) {
    companion object {
        private const val STEAM = 13

        /** IGDB website categories shown as store buttons; the others are plain links. */
        private val storeCategories = setOf(STEAM, 12, 15, 16, 17, 20, 21, 22, 23)

        private val websiteNames = mapOf(
            1 to "Official website", 2 to "Fandom", 3 to "Wikipedia", 4 to "Facebook", 5 to "Twitter", 6 to "Twitch",
            8 to "Instagram", 9 to "YouTube", 10 to "App Store", 11 to "App Store", 12 to "Google Play", 13 to "Steam",
            14 to "Reddit", 15 to "itch.io", 16 to "Epic Games", 17 to "GOG", 18 to "Discord server", 19 to "Bluesky",
            20 to "Battle.net", 21 to "Riot Games", 22 to "Roblox", 23 to "Minecraft",
        )

        private val platformNames = arrayOf("PC", "Xbox", "PlayStation", "iOS", "Android", "Nintendo Switch", "Linux", "macOS")

        /** Discord's game genre ids, in order from 1. */
        private val genreNames = arrayOf(
            "Action", "Action RPG", "Brawler", "Hack and Slash", "Platformer", "Stealth", "Survival", "Adventure",
            "Action Adventure", "Metroidvania", "Open World", "Psychological Horror", "Sandbox", "Survival Horror",
            "Visual Novel", "Driving / Racing", "Vehicular Combat", "Massively Multiplayer", "MMORPG", "Role-Playing",
            "Dungeon Crawler", "Roguelike", "Shooter", "Light Gun", "Shoot 'Em Up", "First-Person Shooter",
            "Dual-Joystick Shooter", "Simulation", "Flight Simulator", "Train Simulator", "Life Simulator", "Fishing",
            "Sports", "Baseball", "Basketball", "Billiards", "Bowling", "Boxing", "Football", "Golf", "Hockey",
            "Skateboarding / Skating", "Snowboarding / Skiing", "Soccer", "Track & Field", "Surfing / Wakeboarding",
            "Wrestling", "Strategy", "4X", "Artillery", "Real-Time Strategy", "Tower Defense", "Turn-Based Strategy",
            "Wargame", "MOBA", "Fighting", "Puzzle", "Card Game", "Education", "Fitness", "Gambling", "Music / Rhythm",
            "Party / Mini Game", "Pinball", "Trivia / Board Game", "Tactical", "Indie", "Arcade", "Point-and-Click",
        )

        private val igdbSize = Pattern.compile("/t_[a-z0-9_]+/")

        /**
         * Loads game [id]'s profile: the full game (which only some accounts may read), else the public application
         * the game runs as. Null if neither could be read. Runs the requests on the calling thread.
         */
        fun load(id: Long): GameDetails? {
            val game = get("/games/$id") ?: get("/applications/$id/rpc") ?: return null
            val extra = game.optJSONObject("supplemental_game_data") ?: JSONObject()

            val screenshots = LinkedHashSet<String>()
            for (hash in texts(game.optJSONArray("screenshot_hashes"))) {
                screenshots.add(cdn("app-assets/$id/game/screenshots/$hash.png", 1024))
            }
            for (url in texts(game.optJSONArray("screenshot_urls")) + texts(extra.optJSONArray("screenshot_urls"))) {
                screenshots.add(sizedForIgdb(url, "t_1080p"))
            }
            val artwork = texts(extra.optJSONArray("artwork_urls")).firstOrNull()?.let { sizedForIgdb(it, "t_1080p") }

            val shots = ArrayList<GameShot>()
            val trailers = HashSet<String>()
            for (list in listOf(game.optJSONArray("trailers"), extra.optJSONArray("trailers"))) {
                for (trailer in jsonObjects(list)) {
                    val asset = text(trailer, "id") ?: continue
                    if (!trailers.add(asset)) continue
                    val owner = text(trailer, "application_id") ?: id.toString()
                    val base = CDN + "app-assets/$owner/store/$asset"
                    val mime = text(trailer, "mime_type") ?: ""
                    val format = mime.substringAfter('/', "")
                    val video = mime.startsWith("video/")
                    shots.add(
                        GameShot(
                            image = if (video) "$base.png?size=1024" else "$base.${format.ifEmpty { "png" }}",
                            clip = if (video) "$base.${format.ifEmpty { "mp4" }}" else null,
                            backdrop = screenshots.firstOrNull() ?: artwork,
                            pixelsWide = above0(trailer, "width"),
                            pixelsHigh = above0(trailer, "height"),
                        ),
                    )
                }
            }
            for (url in screenshots) shots.add(GameShot(url))

            val stores = ArrayList<GameStoreLink>()
            val otherSites = ArrayList<Pair<String, String>>()
            val urls = HashSet<String>()
            for (list in listOf(extra.optJSONArray("websites"), game.optJSONArray("websites"))) {
                for (website in jsonObjects(list)) {
                    val url = text(website, "url") ?: continue
                    if (!urls.add(url)) continue
                    val kind = website.optInt("category")
                    val label = websiteNames[kind] ?: host(url)
                    when {
                        kind !in storeCategories -> otherSites.add(label to url)
                        stores.none { it.category == kind } -> stores.add(GameStoreLink(kind, label, url))
                    }
                }
            }
            val steamUrl = text(extra, "steam_id")?.let { "https://store.steampowered.com/app/$it" }
            if (steamUrl != null && stores.none { it.category == STEAM }) stores.add(0, GameStoreLink(STEAM, "Steam", steamUrl))

            val reviews = extra.optJSONObject("reviews")
            val critic = reviews?.optJSONObject("opencritic")
            val steamJson = reviews?.optJSONObject("steam")
            val scores = GameScores(
                criticScore = critic?.let { number(it, "top_critic_rating")?.toInt() },
                criticTier = critic?.let { number(it, "tier")?.toInt() },
                criticUrl = text(extra, "opencritic_url"),
                steamShare = steamJson?.let { number(it, "rating") },
                steamReviews = steamJson?.let { number(it, "rating_count")?.toInt() },
                steamUrl = steamUrl ?: stores.firstOrNull { it.category == STEAM }?.url,
            )

            val genres = LinkedHashSet<String>()
            for (genre in numbers(game.optJSONArray("genres")) + numbers(extra.optJSONArray("genres"))) {
                if (genre >= 1 && genre <= genreNames.size) genres.add(genreNames[genre - 1])
            }
            val systems = LinkedHashSet<String>()
            for (index in numbers(extra.optJSONArray("platforms")) + numbers(game.optJSONArray("platforms"))) {
                platformNames.getOrNull(index)?.let { systems.add(it) }
            }
            val appCover = (text(game, "cover_image_hash") ?: text(game, "cover_image"))
                ?.let { cdn("app-icons/$id/$it.png", 1024) }

            return GameDetails(
                title = text(game, "name") ?: text(extra, "name"),
                iconHash = text(game, "icon_hash") ?: text(game, "icon") ?: text(extra, "icon_hash"),
                coverImage = text(extra, "cover_image_url")?.let { sizedForIgdb(it, "t_cover_big_2x") },
                art = artwork ?: screenshots.firstOrNull() ?: appCover,
                rank = (number(game, "l30_rank") ?: number(extra, "l30_rank"))?.toInt(),
                kinds = genres.toList(),
                about = text(extra, "summary_localized") ?: text(extra, "summary") ?: text(game, "summary")
                    ?: text(game, "description"),
                madeBy = texts(extra.optJSONArray("developer_names")),
                publishedBy = texts(extra.optJSONArray("publisher_names")),
                released = text(extra, "first_release_date")?.let(::date),
                runsOn = systems.toList(),
                shots = shots,
                stores = stores,
                sites = otherSites,
                scores = scores.takeIf { it.criticScore != null || it.steamShare != null },
            )
        }

        /** A Discord API object, or null on any failure. */
        fun get(route: String): JSONObject? = try {
            val request = Http.Request.newDiscordRNRequest(route)
            try {
                request.setRequestTimeout(15_000)
                val response = request.execute()
                if (response.ok()) JSONObject(response.text()) else null
            } finally {
                request.close()
            }
        } catch (_: Exception) {
            null
        }

        /** A string that isn't null, empty or only spaces. */
        private fun text(json: JSONObject, key: String): String? {
            if (json.isNull(key)) return null
            val value = json.optString(key)
            return if (value.trim().isEmpty()) null else value
        }

        private fun number(json: JSONObject, key: String): Double? {
            if (json.isNull(key)) return null
            val value = json.optDouble(key)
            return if (value.isNaN()) null else value
        }

        private fun texts(array: JSONArray?): List<String> {
            val out = ArrayList<String>()
            var index = 0
            while (array != null && index < array.length()) {
                if (!array.isNull(index)) {
                    val entry = array.optString(index)
                    if (entry.trim().isNotEmpty()) out.add(entry)
                }
                index++
            }
            return out
        }

        private fun numbers(array: JSONArray?): List<Int> {
            val out = ArrayList<Int>()
            var index = 0
            while (array != null && index < array.length()) {
                if (!array.isNull(index)) out.add(array.optInt(index))
                index++
            }
            return out
        }

        private const val CDN = "https://cdn.discordapp.com/"

        /** A file on Discord's CDN, at [size] pixels. */
        fun cdn(path: String, size: Int) = "$CDN$path?size=$size"

        /** A number field, or null when it's missing or not above 0. */
        private fun above0(json: JSONObject, key: String): Int? {
            val value = json.optInt(key)
            return if (value > 0) value else null
        }

        private fun jsonObjects(array: JSONArray?): List<JSONObject> {
            val out = ArrayList<JSONObject>()
            var index = 0
            while (array != null && index < array.length()) {
                array.optJSONObject(index)?.let { out.add(it) }
                index++
            }
            return out
        }

        /** IGDB's image links leave out the protocol and point at thumbnails; this asks for [size] instead. */
        private fun sizedForIgdb(url: String, size: String): String {
            val full = if (url.startsWith("//")) "https:$url" else url
            return if (full.contains("igdb.com")) igdbSize.matcher(full).replaceAll("/$size/") else full
        }

        private fun host(url: String): String = try {
            val host = Uri.parse(url).host ?: url
            if (host.startsWith("www.")) host.substring(4) else host
        } catch (_: Exception) {
            url
        }

        private fun date(iso: String): String = try {
            val parsed = SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(iso.take(10))
            if (parsed == null) iso.take(10) else DateFormat.getDateInstance(DateFormat.MEDIUM).format(parsed)
        } catch (_: Exception) {
            iso.take(10)
        }
    }
}
