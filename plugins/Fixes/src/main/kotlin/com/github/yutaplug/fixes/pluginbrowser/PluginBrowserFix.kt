package com.github.yutaplug.fixes.pluginbrowser

import android.content.Context
import android.graphics.drawable.InsetDrawable
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.aliucord.Utils
import com.discord.utilities.drawable.DrawableCompat
import com.discord.widgets.settings.WidgetSettings
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.ThemeUi
import com.lytefast.flexinput.R
import de.robv.android.xposed.XC_MethodHook

/**
 * Aliucord only installs plugins from links posted in its Discord server. This adds "Browse Plugins" to the Aliucord
 * section of User Settings: [PluginBrowserPage], every plugin in Aliucord's plugin repository, to search, filter and
 * install, update or remove in place.
 */
internal class PluginBrowserFix :
    Fix(
        "PluginBrowser",
        "Plugin browser",
        "Adds Browse Plugins to the Aliucord section of User Settings: every plugin in Aliucord's plugin " +
            "repository, to search, filter by developer or status, and install, update or uninstall in one tap.",
    ) {
    override val alsoReplaces get() = listOf("PluginRepo", "PluginWeb")

    override fun start(context: Context) {
        // Aliucord adds its section in its own after-hook of the same method; the highest priority runs last.
        patcher.patch(
            WidgetSettings::class.java.getDeclaredMethod("onViewBound", View::class.java),
            object : XC_MethodHook(PRIORITY_HIGHEST) {
                override fun afterHookedMethod(call: MethodHookParam) {
                    try {
                        addEntry(call.args[0] as View)
                    } catch (e: Throwable) {
                        logger.error("Couldn't add Browse Plugins to the settings", e)
                    }
                }
            },
        )
    }

    override fun stop(context: Context) {}

    private fun addEntry(screen: View) {
        if (screen.findViewWithTag<View>(ENTRY_TAG) != null) return
        val pluginsRow = rowTitled(screen, "Plugins") ?: return
        val section = pluginsRow.parent as? ViewGroup ?: return
        val ctx = pluginsRow.context
        // The style of Discord's settings rows, in the font Aliucord gives its own.
        val entry = TextView(ctx, null, 0, R.i.UiKit_Settings_Item_Icon)
        entry.tag = ENTRY_TAG
        entry.text = "Browse Plugins"
        entry.typeface = pluginsRow.typeface
        val ripple = TypedValue()
        if (ctx.theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true) && ripple.resourceId != 0) {
            entry.setBackgroundResource(ripple.resourceId)
        }
        val compass = Utils.getResId("ic_compass", "drawable")
        if (compass != 0) {
            val color = ThemeUi.color(ctx, "colorInteractiveNormal", 0xFFB9BBBE.toInt())
            val icon = DrawableCompat.getDrawable(ctx, compass, color)
            // The compass is 20dp and the section's other icons 24dp: padded to their size so the text lines up.
            val side = Math.max(0, (ThemeUi.dp(ctx, 24) - icon.intrinsicWidth) / 2)
            val top = Math.max(0, (ThemeUi.dp(ctx, 24) - icon.intrinsicHeight) / 2)
            entry.setCompoundDrawablesRelativeWithIntrinsicBounds(InsetDrawable(icon, side, top, side, top), null, null, null)
        }
        entry.isClickable = true
        entry.setOnClickListener { Utils.openPageWithProxy(it.context, PluginBrowserPage(plugin)) }
        // Under Plugins, and under the Fixes row when that's there too (it goes right under Plugins).
        val fixesRow = screen.findViewWithTag<View>(FIXES_ROW_TAG)
        val above = if (fixesRow != null && fixesRow.parent === section) fixesRow else pluginsRow
        section.addView(entry, section.indexOfChild(above) + 1, pluginsRow.layoutParams)
    }

    private fun rowTitled(view: View, title: String): TextView? {
        if (view is TextView && view.text?.toString() == title) return view
        if (view !is ViewGroup) return null
        var i = 0
        while (i < view.childCount) {
            val found = rowTitled(view.getChildAt(i), title)
            if (found != null) return found
            i++
        }
        return null
    }

    private companion object {
        const val ENTRY_TAG = "fixes.pluginBrowser"

        /** The "Fixes in settings" row's tag. */
        const val FIXES_ROW_TAG = "fixes.settingsShortcut"
    }
}
