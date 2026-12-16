package com.github.yutaplug.themes

import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import com.aliucord.PluginManager

/** Icons the Fixes plugin draws that themes can replace like Discord's own. Fixes asks for them by these names. */
internal object FixesIcons {
    val NAMES = setOf("ic_rules_channel")

    /** The icon as Fixes ships it, or null when it isn't one or Fixes isn't installed. */
    fun original(name: String): Drawable? {
        if (name !in NAMES) return null
        val resources = PluginManager.plugins["Fixes"]?.resources ?: return null
        val id = resources.getIdentifier(name, "drawable", "com.github.yutaplug.fixes")
        if (id == 0) return null
        // Not getDrawable: theme icons are looked up by number, which can be one of Discord's icons too.
        return BitmapFactory.decodeResource(resources, id)?.let { BitmapDrawable(resources, it) }
    }
}
