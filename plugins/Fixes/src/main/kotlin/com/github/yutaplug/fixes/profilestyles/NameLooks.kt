package com.github.yutaplug.fixes.profilestyles

import com.discord.stores.StoreStream
import com.discord.utilities.guilds.RoleUtils
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.Collections

/**
 * Finds the [NameLook] for a name: the user's display name style, or else their color role's gradient.
 *
 * Display name styles come from Aliucord, which adds `displayNameStyles` to Discord's user classes (a getter on the
 * models, a field on the API user) and has Gson read `display_name_styles` into it. They're read by reflection: the
 * compile-time Discord jar doesn't have them, and an old Aliucord on the phone may not either.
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

    /** The look of a user by id, from Discord's user store. */
    fun ofUserId(userId: Long): NameLook? = ofUser(StoreStream.getUsers().users[userId])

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
            // No colors: only a font.
            if (colors == null || colors.isEmpty()) {
                return if (StyleFonts.has(font)) NameLook(font, 0, intArrayOf()) else null
            }
            return NameLook(font, effect, colors)
        } catch (_: Throwable) {
            return null
        }
    }

    /** The gradient of the role that colors a member's name: their highest role that has a color. */
    fun ofRoles(guildId: Long, roleIds: List<Long>?): NameLook? {
        if (roleIds.isNullOrEmpty() || !RoleGradients.any()) return null
        val roles = StoreStream.getGuilds().roles[guildId] ?: return null
        var colorRole: com.discord.api.role.GuildRole? = null
        for (id in roleIds) {
            val role = roles[id] ?: continue
            if (!RoleUtils.isDefaultColor(role) && RoleUtils.rankIsHigher(role, colorRole)) colorRole = role
        }
        return RoleGradients.look(colorRole?.id ?: return null)
    }

    /** A member's roles, from Discord's member store. */
    fun rolesOf(guildId: Long, userId: Long): List<Long>? =
        StoreStream.getGuilds().members[guildId]?.get(userId)?.roles

    fun clear() {
        made.clear()
        synchronized(readers) { readers.clear() }
    }

    private const val OPAQUE = -0x1000000
}
