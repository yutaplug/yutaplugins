package com.github.yutaplug.fixes.layout

import android.content.Context
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.aliucord.Utils
import com.discord.utilities.drawable.DrawableCompat
import com.discord.widgets.settings.WidgetSettings
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixesSettings
import com.github.yutaplug.fixes.ThemeUi
import com.lytefast.flexinput.R
import de.robv.android.xposed.XC_MethodHook

/**
 * A Fixes row in the Aliucord section of User Settings, right after Plugins, that opens Fixes' settings. Aliucord
 * adds its rows when the settings screen is built (`WidgetSettings.onViewBound`), before this hook runs.
 */
internal class FixesShortcutFix :
    Fix(
        "FixesShortcut",
        "Fixes in settings",
        "Adds Fixes to the Aliucord section of User Settings, under Plugins, to open these settings in one tap.",
    ) {
    /** A Layout option that's on until turned off. */
    override val enabledByDefault get() = true

    override fun start(context: Context) {
        // Aliucord's CoreFeatures adds the Plugins row in its own after-hook. Hooks of the same priority run in an
        // order AliuHook picks at random (by identity hash) for each app start, so at the default priority this one
        // sometimes ran first, found no Plugins row and added nothing. After-hooks run lowest priority first, so the
        // highest priority runs last.
        patcher.patch(
            WidgetSettings::class.java.getDeclaredMethod("onViewBound", View::class.java),
            object : XC_MethodHook(PRIORITY_HIGHEST) {
                override fun afterHookedMethod(call: MethodHookParam) {
                    try {
                        addRow(call.args[0] as View)
                    } catch (e: Throwable) {
                        logger.error("Couldn't add Fixes to the settings", e)
                    }
                }
            },
        )
    }

    override fun stop(context: Context) {}

    private fun addRow(root: View) {
        if (root.findViewWithTag<View>(ROW_TAG) != null) return
        val plugins = findRow(root, "Plugins") ?: return
        val list = plugins.parent as? ViewGroup ?: return
        val context = plugins.context
        // Discord's settings row style, with the font Aliucord gives its own rows.
        val row = TextView(context, null, 0, R.i.UiKit_Settings_Item_Icon).apply {
            tag = ROW_TAG
            text = "Fixes"
            typeface = plugins.typeface
            val pressed = TypedValue()
            if (context.theme.resolveAttribute(android.R.attr.selectableItemBackground, pressed, true) && pressed.resourceId != 0) {
                setBackgroundResource(pressed.resourceId)
            }
            val icon = Utils.getResId("ic_hammer_24dp", "drawable")
            if (icon != 0) {
                val tint = ThemeUi.color(context, "colorInteractiveNormal", 0xFFB9BBBE.toInt())
                setCompoundDrawablesRelativeWithIntrinsicBounds(DrawableCompat.getDrawable(context, icon, tint), null, null, null)
            }
            isClickable = true
            setOnClickListener { view -> Utils.openPageWithProxy(view.context, FixesSettings(plugin)) }
        }
        list.addView(row, list.indexOfChild(plugins) + 1, plugins.layoutParams)
    }

    /** The row titled [title] (Aliucord's rows are plain text views). */
    private fun findRow(view: View, title: String): TextView? {
        if (view is TextView && view.text?.toString() == title) return view
        val group = view as? ViewGroup ?: return null
        var i = 0
        while (i < group.childCount) {
            findRow(group.getChildAt(i++), title)?.let { return it }
        }
        return null
    }

    private companion object {
        const val ROW_TAG = "fixes.settingsShortcut"
    }
}
