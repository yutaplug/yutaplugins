package com.github.yutaplug.fixes.profileboard

import com.aliucord.Http
import com.aliucord.Logger
import com.aliucord.Utils
import org.json.JSONObject
import java.util.Locale
import java.util.regex.Pattern

/**
 * One thing on a wish list: its name, what kind of item it is, its picture and how its tile draws it ([look], one of
 * the `LOOK_` constants, like newer Discord's mobile app). Nitro has no picture and is drawn with Discord's Nitro art.
 */
internal class WishItem(
    val name: String,
    val kind: String?,
    val image: String?,
    val look: Int,
    val owned: Boolean,
    /** Its own SKU, and Discord's details of it, for what a nameplate and a profile frame need besides a picture. */
    val sku: Long = 0L,
    val details: JSONObject? = null,
) {
    companion object {
        /** The picture whole, inside the tile (games and anything else). */
        const val LOOK_FIT = 0

        /** The picture filling the tile, cropped (bundles). */
        const val LOOK_FILL = 1

        /** A decoration, around a placeholder avatar. */
        const val LOOK_DECORATION = 2

        /** Discord's Nitro Wumpus over the NITRO wordmark. */
        const val LOOK_NITRO = 3

        /** A profile effect's thumbnail, as wide as the tile and from its top. */
        const val LOOK_EFFECT = 4

        /** A nameplate, on the middle row of a placeholder member list. */
        const val LOOK_NAMEPLATE = 5

        /** A profile frame, around a placeholder profile. */
        const val LOOK_FRAME = 6
    }
}

/**
 * Wish lists from newer Discord's Shop: a profile response names the person's wish list, and its items come from
 * `GET /wishlists/{id}` (docs.discord.food doesn't cover it; the route and fields are the web app's). Looked up off the
 * main thread once a profile is shown, kept (bounded) and read on the main thread. A person without a wish list, or
 * with an empty one, is kept as an empty list, so their sheet shows no Wish List tab.
 */
internal object Wishlists {
    private val logger = Logger("Fixes/ProfileBoard")

    /** The wish list id each profile response named, by user id; 0 for none. */
    private val listIds = lru<Long, Long>(MAX_PEOPLE)

    /** The items, by user id. */
    private val items = lru<Long, List<WishItem>>(MAX_PEOPLE)

    private val asking = HashSet<Long>()
    private val failedAt = HashMap<Long, Long>()

    /** Told (main thread) with the user whose wish list just arrived. */
    var onLoaded: ((Long) -> Unit)? = null

    /** [userId]'s wish list: null while unknown, empty when they have none. Main thread. */
    fun of(userId: Long): List<WishItem>? {
        val listId = listIds[userId] ?: return null
        return if (listId == 0L) emptyList() else items[userId]
    }

    /** From a profile response's text; any thread. */
    fun take(text: String) {
        val userId: Long
        val listId: Long
        try {
            userId = JSONObject(text).optJSONObject("user")?.optString("id")?.toLongOrNull() ?: return
            listId = listIdIn(text)
        } catch (e: Throwable) {
            logger.error("Couldn't read a profile's wish list", e)
            return
        }
        Utils.mainThread.post {
            listIds[userId] = listId
            // Looked up again when shown: it may have changed since.
            items.remove(userId)
            failedAt.remove(userId)
            onLoaded?.invoke(userId)
        }
    }

    /**
     * The wish list a profile response names. Its field isn't documented, so any field whose name has "wishlist" in
     * it, holding an id (or an object or list with one), is taken.
     */
    private fun listIdIn(text: String): Long {
        val match = WISHLIST_ID.matcher(text)
        if (match.find()) return match.group(1)?.toLongOrNull() ?: 0L
        // Mentioned but not as expected: logged (without ids or other data) so the pattern can be fixed.
        val at = text.indexOf("wishlist")
        if (at >= 0) {
            val around = text.substring(Math.max(0, at - 20), Math.min(text.length, at + 40))
            logger.warn("A profile mentions a wish list in an unknown way: ${SNOWFLAKE.matcher(around).replaceAll("<id>")}")
        }
        return 0L
    }

    /** Looks [userId]'s wish list up if it isn't known yet. Main thread. */
    fun want(userId: Long) {
        val listId = listIds[userId] ?: return
        if (listId == 0L || items.containsKey(userId) || asking.contains(userId)) return
        val failed = failedAt[userId]
        if (failed != null && System.currentTimeMillis() - failed < RETRY_MS) return
        asking.add(userId)
        Utils.threadPool.execute {
            val loaded = try {
                read(get("/wishlists/$listId?source=user_profile&country_code=${Locale.getDefault().country}"))
            } catch (e: Throwable) {
                logger.warn("Couldn't load a wish list: ${e.message}")
                null
            }
            Utils.mainThread.post {
                asking.remove(userId)
                if (loaded == null) {
                    if (failedAt.size >= MAX_PEOPLE) failedAt.clear()
                    failedAt[userId] = System.currentTimeMillis()
                    return@post
                }
                items[userId] = loaded
                onLoaded?.invoke(userId)
            }
        }
    }

    private fun read(text: String): List<WishItem> {
        val list = JSONObject(text).optJSONArray("wishlist_items") ?: return emptyList()
        val read = ArrayList<WishItem>()
        var i = 0
        while (i < list.length()) {
            val entry = list.optJSONObject(i++) ?: continue
            item(entry)?.let(read::add)
        }
        return read
    }

    private fun item(entry: JSONObject): WishItem? {
        val sku = entry.optJSONObject("sku")
        val name = entry.optString("sku_name").takeIf { it.isNotEmpty() } ?: sku?.optString("name")?.takeIf { it.isNotEmpty() } ?: return null
        val owned = entry.optBoolean("is_owned", false)
        val productLine = entry.optInt("sku_product_line", sku?.optInt("product_line", 0) ?: 0)
        if (productLine == PRODUCT_LINE_NITRO) return WishItem(name, "Nitro", null, WishItem.LOOK_NITRO, owned)

        val collectibles = sku?.optJSONObject("tenant_metadata")?.optJSONObject("collectibles")
        val collectible = entry.optJSONObject("collectibles_item") ?: collectibles?.optJSONObject("item")
        val type = collectible?.optInt("type", -1) ?: collectibles?.optInt("type", -1) ?: -1
        val previews = sku?.optJSONObject("preview_asset_paths")
        return when {
            // A bundle's front layer is its items on a profile; mobile fills the tile with it, without the back.
            type == BUNDLE || previews?.has("fg_static") == true ->
                WishItem(name, "Bundle", previews?.optString("fg_static")?.takeIf { it.isNotEmpty() }, WishItem.LOOK_FILL, owned)
            type == DECORATION -> WishItem(name, "Avatar Decoration", collectible?.optString("asset")?.let { decoration(it) }, WishItem.LOOK_DECORATION, owned)
            type == EFFECT -> WishItem(name, "Profile Effect", collectible?.optString("thumbnailPreviewSrc")?.takeIf { it.isNotEmpty() }, WishItem.LOOK_EFFECT, owned)
            type == NAMEPLATE ->
                WishItem(name, "Nameplate", collectible?.optString("asset")?.let { nameplate(it) }, WishItem.LOOK_NAMEPLATE, owned, details = collectible)
            type == FRAME -> {
                val id = collectible?.optString("sku_id")?.toLongOrNull() ?: sku?.optString("id")?.toLongOrNull()
                    ?: entry.optString("sku_id").toLongOrNull() ?: 0L
                WishItem(name, "Profile Frame", null, WishItem.LOOK_FRAME, owned, id, collectible)
            }
            else -> WishItem(name, null, storeImage(sku), WishItem.LOOK_FIT, owned)
        }
    }

    /** docs.discord.food, CDN: Avatar Decoration Preset. */
    private fun decoration(asset: String): String? =
        if (asset.isEmpty()) null else "https://cdn.discordapp.com/avatar-decoration-presets/$asset.png?size=240&passthrough=false"

    /** docs.discord.food, CDN: Nameplate, its still picture. */
    private fun nameplate(path: String): String? = if (path.isEmpty()) null else "https://cdn.discordapp.com/assets/collectibles/${path}static.png"

    /** docs.discord.food, CDN: Store Asset, for anything else that has a thumbnail (a game, say). */
    private fun storeImage(sku: JSONObject?): String? {
        if (sku == null || sku.isNull("thumbnail_asset_id")) return null
        val app = sku.optString("application_id").takeIf { it.isNotEmpty() } ?: return null
        val asset = sku.optString("thumbnail_asset_id").takeIf { it.isNotEmpty() } ?: return null
        return "https://cdn.discordapp.com/app-assets/$app/store/$asset.png?size=256"
    }

    private fun get(route: String): String = Http.Request.newDiscordRNRequest(route, "GET").use { request ->
        request.setRequestTimeout(15_000)
        val response = request.execute()
        if (!response.ok()) throw IllegalStateException("HTTP ${response.statusCode}")
        response.text()
    }

    fun clear() {
        listIds.clear()
        items.clear()
        asking.clear()
        failedAt.clear()
        onLoaded = null
    }

    private fun <K, V> lru(max: Int) = object : LinkedHashMap<K, V>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?) = size > max
    }

    /** `"…wishlist…": "id"`, also inside an object or a list right after the name. */
    private val WISHLIST_ID: Pattern = Pattern.compile("\"[a-z_]*wishlist[a-z_]*\"\\s*:\\s*[\\[{]?\\s*(?:\"id\"\\s*:\\s*)?\"(\\d{15,21})\"")

    private val SNOWFLAKE: Pattern = Pattern.compile("\\d{15,21}")

    // SKU product line (docs.discord.food: SKU Product Line) and collectible item types, from the web app's data.
    private const val PRODUCT_LINE_NITRO = 1
    private const val DECORATION = 0
    private const val EFFECT = 1
    private const val NAMEPLATE = 2
    private const val FRAME = 3
    private const val BUNDLE = 1000

    private const val MAX_PEOPLE = 30
    private const val RETRY_MS = 10 * 60_000L
}
