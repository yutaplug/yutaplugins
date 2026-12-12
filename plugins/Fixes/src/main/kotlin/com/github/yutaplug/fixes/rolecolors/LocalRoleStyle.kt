package com.github.yutaplug.fixes.rolecolors

import com.github.yutaplug.fixes.profilestyles.NameLook
import java.util.Collections

/**
 * The style picked in the settings for colored roles in some servers, drawn on this phone only: Profile effects'
 * name painter asks [lookFor] before using a role's real colors. Holds no views.
 */
internal object LocalRoleStyle {
    @Volatile private var style = RoleColors.Style.SOLID
    @Volatile private var servers: Set<Long> = emptySet()

    /** The second color of a gradient, or null for a shade of each role's own color. */
    @Volatile private var second: Int? = null

    /** Looks already made, by role color, so names don't allocate one on every bind. */
    private val made: MutableMap<Int, NameLook> = Collections.synchronizedMap(
        object : LinkedHashMap<Int, NameLook>(32, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, NameLook>?) = size > 256
        },
    )

    fun set(style: RoleColors.Style, servers: Set<Long>, second: Int?) {
        // Without a server it does nothing, whatever style was saved.
        this.style = if (servers.isEmpty()) RoleColors.Style.SOLID else style
        this.servers = servers
        this.second = second
        made.clear()
    }

    fun off() = set(RoleColors.Style.SOLID, emptySet(), null)

    /** Whether a style is picked for at least one server. */
    val active: Boolean get() = style != RoleColors.Style.SOLID

    fun applies(guildId: Long): Boolean = style != RoleColors.Style.SOLID && guildId in servers

    /** How a role of [color] (RGB, not 0) looks in [guildId], or null to leave the role's own look. */
    fun lookFor(guildId: Long, color: Int): NameLook? {
        val style = style
        if (style == RoleColors.Style.SOLID || guildId !in servers) return null
        made[color]?.let { return it }
        val colors = if (style == RoleColors.Style.HOLOGRAPHIC) {
            RoleColors.HOLOGRAPHIC
        } else {
            RoleColors(color, second ?: RoleColors.shadeOf(color), null)
        }
        val look = NameLook(0, NameLook.ROLE, colors.drawn())
        made[color] = look
        return look
    }
}
