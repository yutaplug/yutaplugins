package com.github.yutaplug.themes

import com.aliucord.Utils
import java.util.concurrent.ConcurrentHashMap

/**
 * Ids of Discord's resources by type and name. Aliucord's `Utils.getResId` remembers a name with the first type anyone
 * asked for, for every plugin. Discord's primary_... names are both colors and attributes, so asking it for the color
 * gave everyone the color's id for the attribute too: the theme's attributes were lost, and texts of other plugins in
 * those colors became invisible (Fixes' debug log).
 */
internal object ResourceIds {
    /** By "type/name"; only Discord's own names are kept, so it can't outgrow them. */
    private val known = ConcurrentHashMap<String, Int>()

    /** The id of Discord's resource [name] of this [type], or 0 when it has none. */
    fun find(name: String, type: String): Int {
        val key = "$type/$name"
        known[key]?.let { return it }
        val id = Utils.appContext.resources.getIdentifier(name, type, "com.discord")
        if (id != 0) known[key] = id
        return id
    }
}
