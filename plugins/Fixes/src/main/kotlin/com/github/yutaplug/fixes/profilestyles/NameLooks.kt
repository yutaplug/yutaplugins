package com.github.yutaplug.fixes.profilestyles

import com.discord.stores.StoreStream
import com.discord.utilities.guilds.RoleUtils
import com.github.yutaplug.fixes.rolecolors.LocalRoleStyle
import org.json.JSONObject
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.Collections

/**
 * Finds the [NameLook] for a name: the user's display name style, or else their color role's gradient.
 *
 * Display name styles come from Aliucord, which adds `displayNameStyles` to Discord's user classes (a getter on the
 * models, a field on the API user) and has Gson read `display_name_styles` into it. They're read by reflection: the
 * compile-time Discord jar doesn't have them, and an old Aliucord on the phone may not either.
 *
 * Only API users get the field from Gson. Aliucord's Decorations core plugin copies it into the users Discord keeps
 * (the user store, a profile's user), so with Decorations turned off they never have one. Styles are therefore also
 * taken from each opened profile's response ([takeProfile]) and used for that person when Discord's users have none.
 */
internal object NameLooks {
    /** How to read the style from each user class: a getter or a field, or nothing (null). */
    private val readers = HashMap<Class<*>, Any?>()

    private var styleClass: Class<*>? = null
    private var fontOf: Method? = null
    private var effectOf: Method? = null
    private var colorsOf: Method? = null

    /** Looks already made, by Discord's style object (which compares by content). */
    private val made: MutableMap<Any, NameLook> = Collections.synchronizedMap(
        object : LinkedHashMap<Any, NameLook>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Any, NameLook>?) = size > 500
        },
    )

    /** The look of [user] (a model or API user), from their display name style. */
    fun ofUser(user: Any?): NameLook? {
        val style = styleOf(user ?: return null) ?: return null
        made[style]?.let { return it }
        val look = convert(style) ?: return null
        made[style] = look
        return look
    }

    /** Styles read from opened profiles, by user id, the most recently opened kept. */
    private val fromProfiles: MutableMap<Long, NameLook> = Collections.synchronizedMap(
        object : LinkedHashMap<Long, NameLook>(32, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, NameLook>?) = size > 300
        },
    )

    /** The look of a user by id, from Discord's user store, or else from their profile if it was opened. */
    fun ofUserId(userId: Long): NameLook? = ofUser(StoreStream.getUsers().users[userId]) ?: fromProfiles[userId]

    /** Styles people picked for one server, by "user:guild", from profiles opened there. The most recently opened kept. */
    private val inServers: MutableMap<String, NameLook> = Collections.synchronizedMap(
        object : LinkedHashMap<String, NameLook>(32, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, NameLook>?) = size > 300
        },
    )

    /** The style someone picked for this server, which wins over their account's there. */
    fun ofMember(userId: Long, guildId: Long): NameLook? =
        if (guildId == 0L || inServers.isEmpty()) null else inServers["$userId:$guildId"]

    /** Keeps the style of a profile response's `guild_member`. Returns a few words for the profile's log line. */
    fun takeMember(userId: Long, guildId: Long, member: JSONObject?): String {
        val style = member?.optJSONObject("display_name_styles")
        val look = style?.let { read(it) }
        if (look != null) inServers["$userId:$guildId"] = look else inServers.remove("$userId:$guildId")
        return if (style == null) "none" else "font ${style.optInt("font_id")}, effect ${style.optInt("effect_id")}"
    }

    private fun read(style: JSONObject): NameLook? {
        val list = style.optJSONArray("colors")
        val colors = IntArray(list?.length() ?: 0)
        var index = 0
        while (index < colors.size) {
            colors[index] = list!!.optInt(index) or OPAQUE
            index++
        }
        return build(style.optInt("font_id"), style.optInt("effect_id"), colors)
    }

    /**
     * Keeps the style of a profile response's `user` ([user], with its id). Runs on the response's thread, before
     * Discord reads the profile, so the header already finds it when it shows the loaded profile.
     *
     * Returns a few words for the profile's log line: whether it has a style, and whether Discord's own user has it
     * too (without it, Aliucord's Decorations plugin is likely off, and only this copy shows the style).
     */
    fun takeProfile(userId: Long, user: JSONObject): String {
        val style = user.optJSONObject("display_name_styles")
        val look = style?.let { read(it) }
        // A profile without a style replaces one kept from before: they may have removed it.
        if (look != null) fromProfiles[userId] = look else fromProfiles.remove(userId)
        // The font and effect ids are logged, so a font Fixes doesn't have yet can be found from a user's log.
        val ids = style?.let { "font ${it.optInt("font_id")}, effect ${it.optInt("effect_id")}" }
        if (look == null) return if (style == null) "none" else "$ids, no colors and a font Fixes doesn't have"
        val inDiscord = try {
            ofUser(StoreStream.getUsers().users[userId]) != null
        } catch (_: Throwable) {
            false
        }
        return if (inDiscord) "yes ($ids)" else "yes ($ids, only in the profile)"
    }

    private fun styleOf(user: Any): Any? {
        val type = user.javaClass
        val reader = synchronized(readers) {
            if (readers.containsKey(type)) {
                readers[type]
            } else {
                findReader(type).also { readers[type] = it }
            }
        } ?: return null
        return try {
            when (reader) {
                is Method -> reader.invoke(user)
                is Field -> reader.get(user)
                else -> null
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun findReader(type: Class<*>): Any? {
        try {
            return type.getMethod("getDisplayNameStyles")
        } catch (_: Throwable) {
        }
        var at: Class<*>? = type
        while (at != null && at != Any::class.java) {
            try {
                return at.getDeclaredField("displayNameStyles").apply { isAccessible = true }
            } catch (_: Throwable) {
            }
            at = at.superclass
        }
        return null
    }

    private fun convert(style: Any): NameLook? {
        try {
            if (styleClass != style.javaClass) {
                val type = style.javaClass
                fontOf = type.getMethod("getFontId")
                effectOf = type.getMethod("getEffectId")
                colorsOf = type.getMethod("getColors")
                styleClass = type
            }
            val font = (fontOf!!.invoke(style) as? Number)?.toInt() ?: 0
            val effect = (effectOf!!.invoke(style) as? Number)?.toInt() ?: 0
            val list = colorsOf!!.invoke(style) as? List<*>
            val colors = list?.mapNotNull { (it as? Number)?.toInt()?.or(OPAQUE) }?.toIntArray()
            return build(font, effect, colors ?: IntArray(0))
        } catch (_: Throwable) {
            return null
        }
    }

    /** A style's look; with no colors, only its font (null when that isn't a known one either). */
    private fun build(font: Int, effect: Int, colors: IntArray): NameLook? {
        if (colors.isEmpty()) return if (StyleFonts.has(font)) NameLook(font, 0, IntArray(0)) else null
        return NameLook(font, effect, colors)
    }

    /** The gradient of the role that colors a member's name: their highest role that has a color. */
    fun ofRoles(guildId: Long, roleIds: List<Long>?): NameLook? {
        if (roleIds.isNullOrEmpty()) return null
        val local = LocalRoleStyle.applies(guildId)
        if (!local && !RoleGradients.any()) return null
        val roles = StoreStream.getGuilds().roles[guildId] ?: return null
        var colorRole: com.discord.api.role.GuildRole? = null
        for (id in roleIds) {
            val role = roles[id] ?: continue
            if (!RoleUtils.isDefaultColor(role) && RoleUtils.rankIsHigher(role, colorRole)) colorRole = role
        }
        colorRole ?: return null
        // The style picked in Enhanced role colors for this server wins, on this phone only.
        if (local) LocalRoleStyle.lookFor(guildId, colorRole.b())?.let { return it }
        return RoleGradients.look(colorRole.id)
    }

    /** A member's roles, from Discord's member store. */
    fun rolesOf(guildId: Long, userId: Long): List<Long>? =
        StoreStream.getGuilds().members[guildId]?.get(userId)?.roles

    /** Drops the style kept from someone's profile, once they took it off. */
    fun forgetProfile(userId: Long) {
        fromProfiles.remove(userId)
    }

    fun clear() {
        made.clear()
        fromProfiles.clear()
        inServers.clear()
        synchronized(readers) { readers.clear() }
    }

    private const val OPAQUE = -0x1000000
}
