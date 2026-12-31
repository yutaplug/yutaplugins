package com.github.yutaplug.fixes.newserversettings

import android.content.res.Resources
import android.graphics.Color
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.onboarding.PickRow
import com.lytefast.flexinput.R

/**
 * The list of a server's settings in newer Discord's groups. Discord's own rows are moved, not copied, so it still
 * shows, hides and opens them itself, and three of its four sections are used on as groups. Rows a plugin added to one
 * of those stay in it, last.
 */
internal class GroupedList(private val list: ViewGroup) {
    private class Group(val section: ViewGroup, val divider: View?, val header: TextView)

    /** What was in each of Discord's sections, and the texts that were changed. */
    private val before = ArrayList<Pair<ViewGroup, List<View>>>()
    private val texts = ArrayList<Pair<TextView, CharSequence>>()
    private val groups = ArrayList<Group>()

    /** Rows of pages this version doesn't have, by their key. */
    private val added = HashMap<String, TextView>()

    fun arrange() {
        val general = section("general_settings") ?: return
        val people = section("user_management") ?: return
        val community = section("community") ?: return
        val monetization = section("server_monetization")
        for (section in listOfNotNull(list, general, people, community)) before.add(section to childrenOf(section))

        val line = part<View>("server_settings_section_community_divider")
        val expression = newSection(line, "Expression")
        val moderation = newSection(line, text("moderation", "Moderation"))
        fill(general, "server_settings_option_overview", "server_settings_option_channels", "server_settings_option_integrations")
        fill(expression.section, "server_settings_emojis_option")
        fill(
            people,
            "server_settings_members_option",
            "server_settings_roles_option",
            "server_settings_instant_invites_option",
            "server_settings_option_vanity_url",
        )
        fill(
            moderation.section,
            "server_settings_option_moderation",
            "server_settings_option_audit_log",
            "server_settings_bans_option",
            "server_settings_option_security",
        )

        groups.add(Group(general, null, headerOf(general) ?: return))
        groups.add(expression)
        groups.add(Group(people, part("server_settings_section_user_management_divider"), headerOf(people) ?: return))
        groups.add(moderation)
        groups.add(Group(community, line, headerOf(community) ?: return))
        rename(groups[2].header, text("people", "People"))
        rename(groups[4].header, text("community", "Community"))
        // Discord calls both this row and the first group's "Overview".
        part<TextView>("server_settings_community_overview_option")?.let { rename(it, text("guild_settings_community", "Community Settings")) }

        // In the groups' order, with what Discord or a plugin has besides them after.
        for ((place, group) in groups.withIndex()) {
            (group.section.parent as? ViewGroup)?.removeView(group.section)
            list.addView(group.section, place)
        }
        if (monetization != null) {
            list.removeView(monetization)
            list.addView(monetization, groups.size)
        }
    }

    /** Adds the row of a page that newer Discord has, at its place in its group. */
    fun addRow(key: String, title: String, own: Resources?, icon: String, open: (View) -> Unit) {
        val after = part<View>(PLACES[key] ?: return) ?: return
        val group = after.parent as? ViewGroup ?: return
        val context = list.context
        val row = TextView(context, null, 0, R.i.UiKit_Settings_Item_Icon)
        row.text = title
        val pressed = TypedValue()
        if (context.theme.resolveAttribute(android.R.attr.selectableItemBackground, pressed, true) && pressed.resourceId != 0) {
            row.background = context.getDrawable(pressed.resourceId)
        }
        val color = ThemeUi.color(context, "colorInteractiveNormal", Color.LTGRAY)
        row.setCompoundDrawablesRelativeWithIntrinsicBounds(PickRow.ownIcon(own, icon, color), null, null, null)
        row.setOnClickListener { open(it) }
        group.addView(
            row,
            group.indexOfChild(after) + 1,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        added[key] = row
    }

    fun show(key: String, shown: Boolean) {
        added[key]?.visibility = if (shown) View.VISIBLE else View.GONE
    }

    /** Hides the groups without a row, and the line above the first one. Discord does so going by its own sections. */
    fun showGroups(canManageServer: Boolean) {
        var first = true
        for ((place, group) in groups.withIndex()) {
            // Discord hides the community section as a whole, and leaves the rows in it as they are.
            val allowed = place != COMMUNITY || canManageServer
            val shown = allowed && childrenOf(group.section).any {
                it !== group.header && it !== group.divider && it.visibility == View.VISIBLE
            }
            group.section.visibility = if (shown) View.VISIBLE else View.GONE
            if (!shown) continue
            group.divider?.visibility = if (first) View.GONE else View.VISIBLE
            first = false
        }
    }

    /** Puts everything back where Discord had it. */
    fun undo() {
        for (row in added.values) (row.parent as? ViewGroup)?.removeView(row)
        added.clear()
        for ((view, text) in texts) view.text = text
        // First out of all of them, as rows were moved between them.
        for ((_, children) in before) for (child in children) (child.parent as? ViewGroup)?.removeView(child)
        for (group in groups) if (before.none { it.first === group.section }) list.removeView(group.section)
        for ((section, children) in before) {
            var at = 0
            while (at < children.size) section.addView(children[at], at++)
        }
        list.tag = null
    }

    private fun section(name: String): ViewGroup? = part("server_settings_section_$name")

    private fun <T : View> part(name: String): T? = list.findViewById(ThemeUi.resourceId(name, "id"))

    /** Discord's own word for it, in the app's language. */
    private fun text(name: String, fallback: String): String {
        val id = ThemeUi.resourceId(name, "string")
        return if (id == 0) fallback else list.resources.getString(id)
    }

    private fun childrenOf(group: ViewGroup): List<View> {
        val all = ArrayList<View>()
        var i = 0
        while (i < group.childCount) all.add(group.getChildAt(i++))
        return all
    }

    /** The section's title: its first text, which has no icon. */
    private fun headerOf(section: ViewGroup): TextView? =
        childrenOf(section).firstOrNull { it is TextView && !it.hasOnClickListeners() && it.id == View.NO_ID } as? TextView

    private fun newSection(like: View?, title: String): Group {
        val context = list.context
        val section = LinearLayout(context)
        section.orientation = LinearLayout.VERTICAL
        section.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        val divider = View(context)
        divider.background = like?.background?.constantState?.newDrawable()
        val size = like?.layoutParams as? ViewGroup.MarginLayoutParams
        section.addView(
            divider,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, size?.height ?: 1).apply { topMargin = size?.topMargin ?: 0 },
        )
        val header = TextView(context, null, 0, R.i.UiKit_Settings_Item_Header)
        header.text = title
        section.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return Group(section, divider, header)
    }

    /** Moves the rows of those names right under [section]'s title, in that order. */
    private fun fill(section: ViewGroup, vararg names: String) {
        val header = childrenOf(section).firstOrNull { it is TextView } ?: return
        var at = section.indexOfChild(header) + 1
        for (name in names) {
            val row = part<View>(name) ?: continue
            (row.parent as ViewGroup).removeView(row)
            section.addView(row, Math.min(at++, section.childCount))
        }
    }

    private fun rename(view: TextView, text: String) {
        texts.add(view to view.text)
        view.text = text
    }

    companion object {
        const val AUTOMOD = "automod"
        const val STICKERS = "stickers"
        const val SOUNDS = "sounds"

        /** The row each added one comes after. Of those after the same row, the one added last is first. */
        private val PLACES = mapOf(
            AUTOMOD to "server_settings_option_moderation",
            STICKERS to "server_settings_emojis_option",
            SOUNDS to "server_settings_emojis_option",
        )

        private const val COMMUNITY = 4
    }
}
