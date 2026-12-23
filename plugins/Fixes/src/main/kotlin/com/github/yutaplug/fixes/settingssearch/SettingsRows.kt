package com.github.yutaplug.fixes.settingssearch

import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView

/** A row of User Settings: its [label], what a tap on it goes to ([target]), and the [section] it's in. */
internal class SettingsRow(val label: TextView, val target: View, val section: String)

/**
 * Finds the rows in User Settings' list as they are now: Discord's, Aliucord's and the ones plugins added, which are all
 * views in the same list. Rows Discord hides are left out; rows in a section folded by Collapsible settings are not.
 */
internal class SettingsRows(private val list: ViewGroup) {
    private val found = ArrayList<SettingsRow>()
    private var section = ""
    private val upsell = DiscordOptions.idOf(list.context, "notification_upsell", "id")

    /** Its own tap opens Nitro's page, though it holds the whole section. */
    private val nitro = DiscordOptions.idOf(list.context, "nitro_settings_container", "id")

    fun find(): List<SettingsRow> {
        look(list)
        return found
    }

    private fun look(group: ViewGroup) {
        var i = 0
        while (i < group.childCount) {
            val view = group.getChildAt(i++)
            if (view.id == upsell && upsell != 0) continue
            if (view.visibility != View.VISIBLE && !isFolded(view)) continue
            if (view is TextView) {
                lookAt(view, group)
            } else if (view is ViewGroup) {
                if (view.hasOnClickListeners() && view.id != nitro) {
                    // One row made of several views, like Set Status: the first text names it.
                    val label = firstText(view)
                    if (label != null) found.add(SettingsRow(label, view, section))
                } else {
                    look(view)
                }
            }
        }
    }

    private fun lookAt(view: TextView, group: ViewGroup) {
        val text = view.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return
        val ends = view.compoundDrawablesRelative
        val hasIcon = ends[0] != null || view.compoundDrawables[0] != null
        // A header made foldable can be tapped too, and has only an arrow at its end.
        if (!hasIcon && (!view.hasOnClickListeners() || ends[2] != null)) {
            // Discord's last header goes on with the app's version.
            section = text.substringBefore('\n').substringBefore(" - ")
            return
        }
        val target = if (view.hasOnClickListeners()) view else if (group.hasOnClickListeners()) group else return
        found.add(SettingsRow(view, target, section))
    }

    /** The container Collapsible settings puts a section's rows in: it has no id, unlike what Discord hides. */
    private fun isFolded(view: View) = view is LinearLayout && view.id == View.NO_ID && !view.hasOnClickListeners()

    private fun firstText(group: ViewGroup): TextView? {
        var i = 0
        while (i < group.childCount) {
            val view = group.getChildAt(i++)
            if (view.visibility != View.VISIBLE) continue
            if (view is TextView && !view.text.isNullOrEmpty()) return view
            if (view is ViewGroup) firstText(view)?.let { return it }
        }
        return null
    }
}
