package com.github.yutaplug.fixes.settingssearch

import android.content.Context
import android.view.ViewGroup
import android.widget.TextView
import com.aliucord.Logger
import com.aliucord.PluginManager
import com.aliucord.Utils
import com.aliucord.entities.Plugin
import com.aliucord.utils.ReflectUtils
import com.discord.app.AppBottomSheet
import com.github.yutaplug.fixes.Fixes
import com.github.yutaplug.fixes.FixesSettings
import com.github.yutaplug.fixes.channellist.ChannelListParts
import java.util.Locale

/** Something the search found: [place] says where it is, and [icon] is the row whose icon it gets, or null for a cog. */
internal class Match(val title: String, val place: String, val icon: TextView?, val open: (Context) -> Unit)

/** Looks through User Settings' rows, the options on Discord's pages, Fixes' options and plugins' settings pages. */
internal class SettingsFinder(private val plugin: Fixes, private val options: DiscordOptions, private val logger: Logger) {
    private class Ranked(val match: Match, val rank: Int)

    fun find(list: ViewGroup, typed: String): List<Match> {
        val words = typed.lowercase(Locale.ROOT).split(' ').filter { it.isNotEmpty() }
        val found = ArrayList<Ranked>()

        /** Best first: the title starts with it, has it, or only the rest does. */
        fun add(match: Match, details: String) {
            val title = match.title.lowercase(Locale.ROOT)
            val rank = if (title.startsWith(words[0]) && words.all { title.contains(it) }) {
                0
            } else if (words.all { title.contains(it) }) {
                1
            } else {
                val all = title + "\n" + details.lowercase(Locale.ROOT)
                if (words.all { all.contains(it) }) 2 else return
            }
            found.add(Ranked(match, rank))
        }

        val rows = SettingsRows(list).find()
        for (row in rows) {
            add(Match(row.label.text.toString().trim(), row.section, row.label) { row.target.performClick() }, "")
        }
        for (option in options.all(list.context)) {
            val id = DiscordOptions.idOf(list.context, option.row, "id")
            // A page whose row is hidden can't be opened.
            val row = rows.firstOrNull { it.label.id == id } ?: continue
            val page = row.label.text.toString()
            // Like the Language header on the Language page.
            if (option.title == page) continue
            add(Match(option.title, page, row.label) { row.target.performClick() }, option.details)
        }
        for (fix in plugin.fixes) {
            if (fix.secret) continue
            val parts = fix.fixOptions.map { it.title } + fix.fixChoices.map { it.title } + fix.fixActions.map { it.title }
            val place = "Fixes, ${fix.category.title}"
            val open = { context: Context -> Utils.openPageWithProxy(context, FixesSettings(plugin).apply { searchFor(fix.title) }) }
            add(Match(fix.title, place, null, open), fix.description + "\n" + fix.replacedPlugins.joinToString("\n"))
            for (part in parts) add(Match(part, "Fixes, ${fix.title}", null, open), "")
        }
        for ((name, other) in PluginManager.plugins) {
            val tab = other.settingsTab ?: continue
            if (other === plugin || !PluginManager.isPluginEnabled(name)) continue
            add(Match(name, "Plugin settings", null) { context -> openTab(context, name, tab) }, "")
        }
        // Keeps the order above among equals.
        return found.sortedBy { it.rank }.take(MOST).map { it.match }
    }

    /** What the Settings button in Aliucord's plugin list does. */
    private fun openTab(context: Context, name: String, tab: Plugin.SettingsTab) {
        try {
            val args = tab.args ?: emptyArray<Any>()
            val page = tab.page
            val sheet = tab.bottomSheet
            if (tab.type == Plugin.SettingsTab.Type.PAGE && page != null) {
                Utils.openPageWithProxy(context, ReflectUtils.invokeConstructorWithArgs(page, *args))
            } else if (tab.type == Plugin.SettingsTab.Type.BOTTOM_SHEET && sheet != null) {
                val manager = ChannelListParts.activityOf(context)?.supportFragmentManager ?: return
                (ReflectUtils.invokeConstructorWithArgs(sheet, *args) as AppBottomSheet).show(manager, "${name}Settings")
            }
        } catch (e: Throwable) {
            logger.error("Couldn't open the settings of $name", e)
            Utils.showToast("Couldn't open the settings of $name")
        }
    }

    private companion object {
        /** More than anyone scrolls through, and each is a view. */
        const val MOST = 40
    }
}
