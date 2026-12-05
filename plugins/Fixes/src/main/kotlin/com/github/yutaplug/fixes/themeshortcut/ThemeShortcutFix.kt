package com.github.yutaplug.fixes.themeshortcut

import android.content.Context
import android.content.ContextWrapper
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.fragment.app.FragmentActivity
import com.aliucord.PluginManager
import com.aliucord.Utils
import com.aliucord.entities.Plugin
import com.aliucord.utils.ReflectUtils
import com.discord.app.AppBottomSheet
import com.discord.app.AppFragment
import com.discord.utilities.drawable.DrawableCompat
import com.discord.widgets.settings.WidgetSettings
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.ThemeUi
import com.lytefast.flexinput.R
import de.robv.android.xposed.XC_MethodHook

/**
 * A row in the Aliucord section of User Settings for each installed and enabled theme plugin ([THEME_PLUGINS]) that
 * has settings, opening them the way Aliucord's plugin list does: a page through the proxy, or a bottom sheet.
 */
internal class ThemeShortcutFix :
    Fix(
        "ThemeShortcut",
        "Theme settings shortcut",
        "If you have the Themer or Themes plugin, adds it to the Aliucord section of User Settings, under Plugins, " +
            "to open its settings in one tap.",
    ) {
    override fun start(context: Context) {
        // Aliucord adds its section in an after-hook at the default priority. After-hooks run lowest priority first,
        // so this one runs after Aliucord's and just before the Fixes and Browse Plugins rows (highest priority),
        // which then go in between Plugins and these rows: Plugins, Fixes, Browse Plugins, then the theme plugins.
        patcher.patch(
            WidgetSettings::class.java.getDeclaredMethod("onViewBound", View::class.java),
            object : XC_MethodHook(PRIORITY_HIGHEST - 1) {
                override fun afterHookedMethod(call: MethodHookParam) {
                    try {
                        addRows(call.args[0] as View)
                    } catch (e: Throwable) {
                        logger.error("Couldn't add the theme plugins to the settings", e)
                    }
                }
            },
        )
    }

    override fun stop(context: Context) {}

    private fun addRows(screen: View) {
        val pluginsRow = titled(screen, "Plugins") ?: return
        val section = pluginsRow.parent as? ViewGroup ?: return
        var at = section.indexOfChild(pluginsRow) + 1
        for (name in THEME_PLUGINS) {
            val tag = TAG_PREFIX + name
            if (screen.findViewWithTag<View>(tag) != null) continue
            val target = PluginManager.plugins[name] ?: continue
            if (!PluginManager.isPluginEnabled(name) || target.settingsTab == null) continue
            section.addView(row(pluginsRow, name, tag), at++, pluginsRow.layoutParams)
        }
    }

    /** Discord's settings row style with Aliucord's font, and Discord's Appearance icon. */
    private fun row(pluginsRow: TextView, name: String, tag: String): TextView {
        val ctx = pluginsRow.context
        return TextView(ctx, null, 0, R.i.UiKit_Settings_Item_Icon).apply {
            this.tag = tag
            text = name
            typeface = pluginsRow.typeface
            val ripple = TypedValue()
            if (ctx.theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true) && ripple.resourceId != 0) {
                setBackgroundResource(ripple.resourceId)
            }
            val icon = Utils.getResId("ic_theme_24dp", "drawable")
            if (icon != 0) {
                val tint = ThemeUi.color(ctx, "colorInteractiveNormal", 0xFFB9BBBE.toInt())
                setCompoundDrawablesRelativeWithIntrinsicBounds(DrawableCompat.getDrawable(ctx, icon, tint), null, null, null)
            }
            isClickable = true
            setOnClickListener { open(it, name) }
        }
    }

    /** Opens [name]'s settings, looked up again in case the plugin was reloaded since the row was made. */
    @Suppress("UNCHECKED_CAST")
    private fun open(clicked: View, name: String) {
        val tab = PluginManager.plugins[name]?.settingsTab
        if (tab == null) {
            Utils.showToast("$name has no settings right now")
            return
        }
        try {
            val args = tab.args ?: arrayOf()
            when {
                tab.type == Plugin.SettingsTab.Type.BOTTOM_SHEET && tab.bottomSheet != null -> {
                    val sheet = ReflectUtils.invokeConstructorWithArgs<Any>(tab.bottomSheet as Class<Any>, *args) as AppBottomSheet
                    val activity = activityOf(clicked) ?: return
                    sheet.show(activity.supportFragmentManager, name + "Settings")
                }
                tab.page != null -> {
                    val page = ReflectUtils.invokeConstructorWithArgs<Any>(tab.page as Class<Any>, *args) as AppFragment
                    Utils.openPageWithProxy(clicked.context, page)
                }
            }
        } catch (e: Throwable) {
            logger.error("Couldn't open $name's settings", e)
            Utils.showToast("Couldn't open $name's settings")
        }
    }

    private fun activityOf(view: View): FragmentActivity? {
        var context: Context? = view.context
        while (context is ContextWrapper) {
            if (context is FragmentActivity) return context
            context = context.baseContext
        }
        return Utils.appActivity
    }

    private fun titled(view: View, title: String): TextView? {
        if (view is TextView && view.text?.toString() == title) return view
        if (view !is ViewGroup) return null
        var i = 0
        while (i < view.childCount) {
            titled(view.getChildAt(i++), title)?.let { return it }
        }
        return null
    }

    private companion object {
        /** The theme plugins this adds, by their Aliucord name, in this order. */
        val THEME_PLUGINS = arrayOf("Themer", "Themes")
        const val TAG_PREFIX = "fixes.themeShortcut."
    }
}
