package com.github.yutaplug.fixes.profilepickers

import com.aliucord.Http
import com.aliucord.Logger
import com.discord.utilities.time.TimeUtils
import org.json.JSONArray
import org.json.JSONObject

/** The kinds of items [ItemSheet] picks from. [type] is the item's number in Discord's shop. */
internal enum class ItemKind(
    val type: Int,
    val saveAs: String,
    val title: String,
    val owned: String,
    val empty: String,
    val failed: String,
) {
    DECORATION(
        0,
        "avatar_decoration_sku_id",
        "Change Avatar Decoration",
        "Your avatar decorations",
        "You don't own any avatar decorations yet.",
        "Couldn't load your avatar decorations.",
    ),
    NAMEPLATE(
        2,
        "nameplate_sku_id",
        "Change Nameplate",
        "Your nameplates",
        "You don't own any nameplates yet.",
        "Couldn't load your nameplates.",
    ),
    EFFECT(
        1,
        WornProfile.SAVE_AS,
        "Change Profile Effect",
        "Your profile effects",
        "You don't own any profile effects yet.",
        "Couldn't load your profile effects.",
    ),
    FRAME(
        3,
        WornProfile.SAVE_AS,
        "Change Profile Frame",
        "Your profile frames",
        "You don't own any profile frames yet.",
        "Couldn't load your profile frames.",
    ),
    ;

    /** Whether it's part of your profile ([WornProfile]), not of your account. */
    val onProfile get() = this == EFFECT || this == FRAME

    fun of(worn: Worn): LookItem? = when (this) {
        DECORATION -> worn.decoration
        NAMEPLATE -> worn.nameplate
        else -> worn.profile?.of(this)
    }
}

/** The items you own (`GET /users/@me/collectibles-purchases`), and those you wear. */
internal class OwnedItems private constructor(private val items: Map<ItemKind, List<LookItem>>) {
    fun of(kind: ItemKind): List<LookItem> = items[kind] ?: emptyList()

    /** [item], one you wear, with its name and picture when they're known. */
    fun known(kind: ItemKind, item: LookItem): LookItem = of(kind).firstOrNull { it.sku == item.sku } ?: item

    /** Whether everything in [worn] is in here. */
    fun hasAll(worn: Worn): Boolean = ItemKind.values().none { kind ->
        val item = kind.of(worn)
        item != null && of(kind).none { it.sku == item.sku }
    }

    companion object {
        const val UNKNOWN = "Current one"

        /** Loads them; not on the main thread. Throws when Discord can't be asked. */
        fun load(worn: Worn, logger: Logger): OwnedItems {
            val products = JSONArray(get("/users/@me/collectibles-purchases"))
            val found = HashMap<ItemKind, LinkedHashMap<Long, LookItem>>()
            for (kind in ItemKind.values()) found[kind] = LinkedHashMap()
            val now = System.currentTimeMillis()
            var i = 0
            while (i < products.length()) {
                val product = products.optJSONObject(i++) ?: continue
                val end = product.text("expires_at")?.let { TimeUtils.parseUTCDate(it) } ?: 0L
                if (end == 0L || end > now) take(product, found)
            }
            // One you wear without having bought it, or whose purchase isn't listed.
            for (kind in ItemKind.values()) {
                val item = kind.of(worn) ?: continue
                val list = found.getValue(kind)
                if (list.containsKey(item.sku)) continue
                try {
                    take(JSONObject(get("/collectibles-products/${item.sku}")), found, only = item.sku)
                } catch (e: Throwable) {
                    logger.warn("Couldn't load collectible ${item.sku}: ${e.message}")
                }
                if (!list.containsKey(item.sku)) list[item.sku] = item
            }
            return OwnedItems(found.mapValues { ArrayList(it.value.values) })
        }

        private fun get(route: String): String = Http.Request.newDiscordRNRequest(route, "GET").use {
            it.setRequestTimeout(20_000).execute().text()
        }

        /** Adds what's in [product]. A bundle's own products go first: they have each item's name, it has the bundle's. */
        private fun take(product: JSONObject, found: Map<ItemKind, MutableMap<Long, LookItem>>, only: Long? = null) {
            val parts = product.optJSONArray("bundled_products")
            var part = 0
            while (parts != null && part < parts.length()) parts.optJSONObject(part++)?.let { take(it, found, only) }

            val name = product.text("name")
            val items = product.optJSONArray("items") ?: return
            var i = 0
            while (i < items.length()) {
                val item = items.optJSONObject(i++) ?: continue
                val kind = ItemKind.values().firstOrNull { it.type == item.optInt("type", -1) } ?: continue
                val sku = item.text("sku_id")?.toLongOrNull() ?: continue
                if (only != null && sku != only) continue
                val list = found.getValue(kind)
                if (list.containsKey(sku)) continue
                list[sku] = when (kind) {
                    ItemKind.EFFECT -> LookItem(sku, item.text("thumbnailPreviewSrc") ?: "", null, name ?: item.text("title"), item)
                    ItemKind.FRAME -> LookItem(sku, "", null, name ?: item.text("label"), item)
                    else -> LookItem(sku, item.text("asset") ?: continue, item.text("palette"), name)
                }
            }
        }
    }
}
