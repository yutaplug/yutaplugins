package com.github.yutaplug.fixes.profilepickers

import com.github.yutaplug.fixes.modernlayout.BarLooks
import com.github.yutaplug.fixes.profilestyles.NameLook
import com.github.yutaplug.fixes.profilestyles.StyleFonts
import org.json.JSONObject

/** An avatar decoration, a nameplate, or a profile effect or frame. [name] is only known once the list of what you own has loaded. */
internal class LookItem(
    val sku: Long,
    /** The path of its picture. For a profile effect, the link of its small one; empty for a profile frame. */
    val asset: String,
    val palette: String?,
    val name: String?,
    /** The whole item as Discord's shop has it, for profile effects and frames, which are drawn from it. */
    val details: JSONObject? = null,
)

/**
 * The effect and frame your profile wears. They're saved together with whatever else the profile's list has: Discord
 * takes the whole list at once, so what this app doesn't know has to be sent back too.
 */
internal class WornProfile private constructor(private val list: List<Entry>) {
    private class Entry(val type: Int, val item: LookItem)

    fun of(kind: ItemKind): LookItem? = list.firstOrNull { it.type == kind.type }?.item

    /** This, with [item] as its effect or frame, or none for null. */
    fun with(kind: ItemKind, item: LookItem?): WornProfile {
        val others = list.filter { it.type != kind.type }
        return WornProfile(if (item == null) others else others + Entry(kind.type, item))
    }

    fun skus(): List<Long> = list.map { it.item.sku }

    companion object {
        const val LIST = "collectibles"

        /** What the web app saves the list as, with `PATCH /users/@me/profile`. */
        const val SAVE_AS = "collectibles_sku_ids"

        /** From `user_profile` in a profile's response, or the answer to changing it. */
        fun of(profile: JSONObject): WornProfile {
            val found = ArrayList<Entry>()
            val items = profile.optJSONArray(LIST)
            var i = 0
            while (items != null && i < items.length()) {
                val item = items.optJSONObject(i++) ?: continue
                val sku = item.text("sku_id")?.toLongOrNull() ?: continue
                found.add(Entry(item.optInt("type", -1), LookItem(sku, "", null, null)))
            }
            return WornProfile(found)
        }
    }
}

/** A server's tag; [text] is null for a server without one. */
internal class ServerTag(val serverId: Long, val text: String?, private val badge: String?) {
    val badgeUrl get() = badge?.let { "https://cdn.discordapp.com/guild-tag-badges/$serverId/$it.png" }
}

/** A display name style as Discord saves it. Colors are RGB; none means the effect's default color. */
internal data class NameStyle(val font: Int, val effect: Int, val colors: List<Int>) {
    /** How it's drawn, or null when it looks like no style. */
    fun look(): NameLook? {
        if (colors.isEmpty()) return if (StyleFonts.has(font)) NameLook(font, 0, IntArray(0)) else null
        return NameLook(font, effect, IntArray(colors.size) { colors[it] or OPAQUE })
    }

    private companion object {
        const val OPAQUE = -0x1000000
    }
}

/** What your account wears now. [profile] is null until Discord said what your profile has. */
internal class Worn(
    val decoration: LookItem?,
    val nameplate: LookItem?,
    val style: NameStyle?,
    val tag: ServerTag?,
    val profile: WornProfile? = null,
) {
    fun with(profile: WornProfile) = Worn(decoration, nameplate, style, tag, profile)

    /** This, with what [user] (your account in one of Discord's answers) says. What it leaves out stays. */
    fun with(user: JSONObject) = Worn(
        if (user.has(DECORATION)) item(user.optJSONObject(DECORATION)) else decoration,
        if (user.has(COLLECTIBLES)) item(user.optJSONObject(COLLECTIBLES)?.optJSONObject("nameplate")) else nameplate,
        if (user.has(STYLE)) style(user.optJSONObject(STYLE)) else style,
        if (user.has(SERVER)) tag(user.optJSONObject(SERVER)) else tag,
        profile,
    )

    companion object {
        const val DECORATION = "avatar_decoration_data"
        const val COLLECTIBLES = "collectibles"
        const val STYLE = "display_name_styles"
        const val SERVER = "primary_guild"

        /**
         * What Discord's own user [me] says, so the page has something to show before Discord answers. Only complete
         * while Aliucord's Decorations plugin is on, which fills these in.
         */
        fun of(me: Any): Worn {
            val decoration = BarLooks.read(me, "avatarDecorationData")
            val nameplate = BarLooks.read(BarLooks.read(me, "collectibles"), "nameplate")
            val style = BarLooks.read(me, "displayNameStyles")
            val server = BarLooks.read(me, "primaryGuild")
            return Worn(
                itemOf(decoration),
                itemOf(nameplate),
                style?.let {
                    NameStyle(
                        BarLooks.read(it, "fontId") as? Int ?: return@let null,
                        BarLooks.read(it, "effectId") as? Int ?: return@let null,
                        rgb(BarLooks.read(it, "colors") as? List<*>),
                    )
                },
                server?.takeIf { BarLooks.read(it, "identityEnabled") == true }?.let {
                    val id = BarLooks.read(it, "identityGuildId") as? Long ?: return@let null
                    ServerTag(id, BarLooks.read(it, "tag") as? String ?: return@let null, BarLooks.read(it, "badge") as? String)
                },
            )
        }

        private fun itemOf(data: Any?): LookItem? {
            val asset = BarLooks.read(data, "asset") as? String ?: return null
            val sku = BarLooks.read(data, "skuId") as? Long ?: return null
            return LookItem(sku, asset, BarLooks.read(data, "palette") as? String, null)
        }

        private fun rgb(colors: List<*>?): List<Int> = colors?.mapNotNull { (it as? Number)?.toInt()?.and(0xFFFFFF) } ?: emptyList()

        private fun item(data: JSONObject?): LookItem? {
            val asset = data?.text("asset") ?: return null
            return LookItem(data.text("sku_id")?.toLongOrNull() ?: return null, asset, data.text("palette"), null)
        }

        private fun style(data: JSONObject?): NameStyle? {
            data ?: return null
            val list = data.optJSONArray("colors")
            val colors = ArrayList<Int>()
            var i = 0
            while (list != null && i < list.length()) colors.add(list.optInt(i++) and 0xFFFFFF)
            return NameStyle(data.optInt("font_id"), data.optInt("effect_id"), colors)
        }

        private fun tag(data: JSONObject?): ServerTag? {
            if (data == null || !data.optBoolean("identity_enabled")) return null
            val id = data.text("identity_guild_id")?.toLongOrNull() ?: return null
            return ServerTag(id, data.text("tag") ?: return null, data.text("badge"))
        }
    }
}

/** The text at [key], or null when it's missing, null or empty (Android's `optString` turns a null into "null"). */
internal fun JSONObject.text(key: String): String? = if (isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }
