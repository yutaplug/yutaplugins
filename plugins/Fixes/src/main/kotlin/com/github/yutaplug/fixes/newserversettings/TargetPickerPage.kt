package com.github.yutaplug.fixes.newserversettings

import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Utils
import com.aliucord.fragments.SettingsPage
import com.discord.api.channel.Channel
import com.discord.stores.StoreStream
import com.discord.utilities.guilds.RoleUtils
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.github.yutaplug.fixes.onboarding.PickRow
import com.github.yutaplug.fixes.onboarding.ServerChannels
import com.github.yutaplug.fixes.serverlinks.ServerPages
import com.github.yutaplug.fixes.serversettings.CommandRules
import com.github.yutaplug.fixes.serversettings.CommandTargets
import com.github.yutaplug.fixes.serversettings.commandSearchBox
import com.github.yutaplug.fixes.updater.UpdaterUi
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.button.MaterialButton
import java.util.Locale

/**
 * Picks some of a server's roles (without @everyone) or channels, [most] at once, starting with [before]. What's
 * already picked but can't be shown, like a channel you can't see, stays picked. With [forAlerts] it's one text or
 * announcement channel, and a tap on it is enough.
 */
internal class TargetPickerPage(
    private val guildId: Long,
    private val title: String,
    private val channels: Boolean,
    private val before: Set<Long>,
    private val most: Int,
    private val forAlerts: Boolean,
    private val onPicked: (Set<Long>) -> Unit,
) : SettingsPage() {
    private val type = if (channels) CommandRules.CHANNEL else CommandRules.ROLE
    private val targets = CommandTargets(guildId)
    private val picked = LinkedHashSet(before)
    private val rows = ArrayList<Pair<String, View>>()
    private var query = ""
    private var open = false
    private var done: MaterialButton? = null
    private var card: LinearLayout? = null
    private var note: TextView? = null

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        open = true
        val context = linearLayout.context
        ServerPages.prepare(linearLayout)
        setActionBarTitle(title)
        StoreStream.getGuilds().getGuild(guildId)?.name?.let { setActionBarSubtitle(it) }

        val pinned = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        pinned.setBackgroundColor(ThemeUi.color(context, "colorBackgroundPrimary", Color.DKGRAY))
        pinned.addView(
            commandSearchBox(context, if (channels) "Search channels" else "Search roles") { typed ->
                query = typed.removePrefix(if (channels) "#" else "@")
                filter()
            },
        )
        if (!forAlerts) {
            val button = UpdaterUi.button(context, "", UpdaterUi.Kind.PRIMARY) { finish() }
            val side = ThemeUi.dp(context, 12)
            pinned.addView(
                button,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ThemeUi.dp(context, 44))
                    .apply { setMargins(side, 0, side, ThemeUi.dp(context, 8)) },
            )
            done = button
            showCount()
        }
        // Under the toolbar, in its app bar, it stays on screen while the page scrolls.
        val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        (headerBar.parent as? AppBarLayout)?.addView(pinned, params) ?: addView(pinned)

        card = PickRow.card(context).also { addView(it) }
        note = ServerPages.note(context, "").also { addView(it) }
        addRows(if (channels) channelIds() else roleIds(), 0)
    }

    override fun onDestroyView() {
        open = false
        rows.clear()
        done = null
        card = null
        note = null
        super.onDestroyView()
    }

    private fun finish() {
        onPicked(LinkedHashSet(picked))
        ChannelListParts.activityOf(linearLayout.context)?.finish()
    }

    private fun showCount() {
        done?.text = if (picked.isEmpty()) "Done" else "Done (${picked.size})"
    }

    private fun channelIds(): List<Long> {
        val ids = ArrayList<Long>()
        for (group in ServerChannels.groupsOf(guildId)) {
            for (channel in group.channels) {
                if (forAlerts && channel.D() != Channel.GUILD_TEXT && channel.D() != Channel.GUILD_ANNOUNCEMENT) continue
                ids.add(channel.k())
            }
        }
        return ids
    }

    private fun roleIds(): List<Long> = targets.roles().values.filter { it.a() != guildId }
        .sortedWith(RoleUtils.getROLE_COMPARATOR()).map { it.a() }

    /** A few at a time, as a big server has hundreds. */
    private fun addRows(ids: List<Long>, from: Int) {
        val card = card ?: return
        if (!open) return
        val until = Math.min(from + ROWS_AT_ONCE, ids.size)
        var at = from
        while (at < until) {
            val id = ids[at++]
            val name = targets.nameOf(id, type) ?: continue
            val row = rowFor(id, name)
            row.lineShown = at < ids.size
            rows.add(name.lowercase(Locale.ROOT) to row.view)
            card.addView(row.view)
        }
        filter()
        if (until < ids.size) Utils.mainThread.post { addRows(ids, until) }
    }

    private fun rowFor(id: Long, name: String): PickRow {
        val row = PickRow(linearLayout.context, name, targets.detailOf(id, type))
        targets.showIcon(row.icon, id, type)
        row.check.visibility = if (forAlerts) View.GONE else View.VISIBLE
        row.check.isChecked = id in picked
        row.view.setOnClickListener {
            if (forAlerts) {
                picked.clear()
                picked.add(id)
                finish()
                return@setOnClickListener
            }
            if (!picked.remove(id)) {
                if (picked.size >= most) Utils.showToast("You can pick $most at most") else picked.add(id)
            }
            row.check.isChecked = id in picked
            showCount()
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
            channels -> "There are no channels to pick."
            else -> "This server has no roles yet."
        }
    }

    private companion object {
        const val ROWS_AT_ONCE = 25
    }
}
