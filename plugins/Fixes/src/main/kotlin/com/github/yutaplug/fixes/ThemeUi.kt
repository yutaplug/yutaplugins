package com.github.yutaplug.fixes

import android.content.Context
import android.os.Build
import com.aliucord.Utils
import com.discord.stores.StoreStream
import com.discord.utilities.color.ColorCompat
import com.lytefast.flexinput.R
import java.util.concurrent.ConcurrentHashMap

/** Sizes and theme colors shared by the fixes' screens and drawing. */
internal object ThemeUi {
    fun dp(context: Context, value: Int): Int = (value * context.resources.displayMetrics.density + 0.5f).toInt()

    /**
     * Resource ids by "type/name". Not `Utils.getResId`: it remembers a name with the first type any plugin asked for,
     * and the primary_... names are both colors and attributes, with an id each (text in such a color was invisible).
     */
    private val ids = ConcurrentHashMap<String, Int>()

    /** The id of Discord's resource [name] of that [type] ("attr", "color"), or 0 when there's none. */
    fun resourceId(name: String, type: String): Int {
        val key = "$type/$name"
        return ids[key] ?: Utils.appContext.resources.getIdentifier(name, type, "com.discord").also { ids[key] = it }
    }

    /** A Discord theme color by its attribute name, or [fallback] when the theme doesn't have it. */
    fun color(context: Context, attribute: String, fallback: Int): Int {
        val id = resourceId(attribute, "attr")
        return if (id == 0) fallback else ColorCompat.getThemedColor(context, id)
    }

    /**
     * A faint version of the theme's text color, for lines and buttons. Discord's own colors for them
     * (`colorBackgroundModifier...`) are fixed greys, which custom themes can't change.
     */
    fun faint(context: Context): Int = (color(context, "colorInteractiveActive", -1) and 0xFFFFFF) or (0x1A shl 24)

    /**
     * Gives [target], which has Android's default theme, the one of [screen]. Nothing here holds the screen.
     *
     * Up to Android 9, `setTo` only copies Android's own attributes between contexts whose resources were loaded
     * apart, and Discord's screens always have their own: all of Discord's are lost, and its views fail to inflate.
     * There, [target] gets Discord's dark or light theme itself, without what a custom theme changed on the screen.
     */
    fun copyTheme(screen: Context, target: Context) {
        if (Build.VERSION.SDK_INT >= 29 || screen.assets === target.assets) {
            target.theme.setTo(screen.theme)
            return
        }
        // The same choice as in Discord's AppActivity.onCreate.
        val style = when (StoreStream.getUserSettingsSystem().theme) {
            "light" -> R.i.AppTheme_Light
            "pureEvil" -> R.i.AppTheme_Dark_Evil
            else -> R.i.AppTheme_Dark
        }
        target.theme.applyStyle(style, true)
    }
}
