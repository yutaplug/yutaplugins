package com.github.yutaplug.fixes.channelmedia

import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Utils
import com.aliucord.fragments.SettingsPage
import com.discord.stores.StoreStream
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.onboarding.PickRow
import com.github.yutaplug.fixes.onboarding.ServerChannels
import com.github.yutaplug.fixes.serverlinks.ServerPages
import com.github.yutaplug.fixes.serversettings.CommandRules
import com.github.yutaplug.fixes.serversettings.CommandTargets
import com.github.yutaplug.fixes.serversettings.commandSearchBox
import com.google.android.material.appbar.AppBarLayout
import java.util.Locale

/**
 * Picks the channels of one server without a Media button, listed in the server's own order. A tap is saved at once.
 *
 * Run by Aliucord's page proxy: never checks whether it's added (see CLAUDE.md).
 */
internal class HiddenChannelsPage(private val fix: ChannelMediaFix, private val guildId: Long) : SettingsPage() {
    private val targets = CommandTargets(guildId)
    private val picked = LinkedHashSet<Long>()

    /** Each row with the name the search looks through. */
    private val rows = ArrayList<Pair<String, View>>()
    private var query = ""
    private var open = false
    private var card: LinearLayout? = null
    private var note: TextView? = null

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        open = true
        val context = linearLayout.context
        ServerPages.prepare(linearLayout)
        setActionBarTitle("Hide the button in")
        StoreStream.getGuilds().getGuild(guildId)?.name?.let { setActionBarSubtitle(it) }
        picked.clear()
        picked.addAll(fix.hiddenChannels())

        val pinned = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        pinned.setBackgroundColor(ThemeUi.color(context, "colorBackgroundPrimary", Color.DKGRAY))
        pinned.addView(
            commandSearchBox(context, "Search channels") { typed ->
                query = typed.removePrefix("#")
                filter()
            },
        )
        // Under the toolbar, in its app bar, it stays on screen while the page scrolls.
        val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        (headerBar.parent as? AppBarLayout)?.addView(pinned, params) ?: addView(pinned)

        val words = if (guildId in fix.hiddenPlaces()) {
            "You picked this whole server, so none of its channels have the Media button. Untick the server to hide it only " +
                "in the channels you pick here."
        } else {
            "The channels you pick here, and their threads and posts, don't have the Media button above the member list."
        }
        addView(ServerPages.note(context, words))
        card = PickRow.card(context).also { addView(it) }
        note = ServerPages.note(context, "").also { addView(it) }
        addRows(ServerChannels.groupsOf(guildId).flatMap { group -> group.channels.map { it.k() } }, 0)
    }

    override fun onDestroyView() {
        open = false
        rows.clear()
        card = null
        note = null
        super.onDestroyView()
    }

    /** A few at a time, as a big server has hundreds. */
    private fun addRows(ids: List<Long>, from: Int) {
        val card = card ?: return
        if (!open) return
        val until = Math.min(from + ROWS_AT_ONCE, ids.size)
        var at = from
        while (at < until) {
            val id = ids[at++]
            val name = targets.nameOf(id, CommandRules.CHANNEL) ?: continue
            val row = rowFor(id, name)
            row.lineShown = at < ids.size
            rows.add(name.lowercase(Locale.ROOT) to row.view)
            card.addView(row.view)
        }
        filter()
        if (until < ids.size) Utils.mainThread.post { addRows(ids, until) }
    }

    private fun rowFor(id: Long, name: String): PickRow {
        val row = PickRow(linearLayout.context, name, targets.detailOf(id, CommandRules.CHANNEL))
        targets.showIcon(row.icon, id, CommandRules.CHANNEL)
        row.check.visibility = View.VISIBLE
        row.check.isChecked = id in picked
        row.view.setOnClickListener {
            if (!picked.remove(id)) picked.add(id)
            row.check.isChecked = id in picked
            fix.saveHiddenChannels(picked)
        }
        return row
    }

    private fun filter() {
        var found = 0
        for ((name, view) in rows) {
            val shown = query.isEmpty() || name.contains(query)
            view.visibility = if (shown) View.VISIBLE else View.GONE
            if (shown) found++
        }
        card?.visibility = if (found == 0) View.GONE else View.VISIBLE
        note?.text = when {
            found > 0 -> ""
            query.isNotEmpty() -> "Nothing matches your search."
            else -> "There are no channels to pick."
        }
    }

    private companion object {
        const val ROWS_AT_ONCE = 25
    }
}
