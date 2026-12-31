package com.github.yutaplug.fixes.channelmedia

import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import com.aliucord.Utils
import com.aliucord.fragments.SettingsPage
import com.aliucord.wrappers.ChannelWrapper
import com.discord.api.channel.ChannelUtils
import com.discord.stores.StoreStream
import com.discord.utilities.icon.IconUtils
import com.discord.utilities.images.MGImages
import com.github.yutaplug.fixes.RoundPicture
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.newserversettings.roles.RoleCards
import com.github.yutaplug.fixes.onboarding.PickRow
import com.github.yutaplug.fixes.serverlinks.ServerPages
import com.github.yutaplug.fixes.serversettings.commandSearchBox
import com.github.yutaplug.fixes.squareavatars.AvatarShape
import com.google.android.material.appbar.AppBarLayout
import java.util.Locale

/**
 * Picks the servers and DMs without a Media button. The ones already picked come first, then your servers in their own
 * order and your DMs by their latest message. A tap is saved at once. A server's arrow opens [HiddenChannelsPage].
 *
 * Run by Aliucord's page proxy: never checks whether it's added (see CLAUDE.md).
 */
internal class HiddenPlacesPage(private val fix: ChannelMediaFix) : SettingsPage() {
    private class Place(val id: Long, val name: String, val detail: String, val icon: String?, val isServer: Boolean) {
        private val words = "$name\n$detail".lowercase(Locale.ROOT)

        fun matches(typed: String) = typed.isEmpty() || words.contains(typed)
    }

    private class Section(val header: View, val card: LinearLayout)

    private val picked = LinkedHashSet<Long>()

    /** How many single channels are picked, by server. */
    private var channelCounts: Map<Long, Int> = emptyMap()

    /** The server whose channels are open on top of this page, with its row. */
    private var opened: Pair<PickRow, Long>? = null
    private var places: List<Place> = emptyList()
    private var servers: Section? = null
    private var dms: Section? = null
    private var note: TextView? = null

    /** Goes up with each new list, so an older one stops adding rows. */
    private var list = 0

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        val context = linearLayout.context
        ServerPages.prepare(linearLayout)
        setActionBarTitle("Hide the button in")
        setActionBarSubtitle(fix.title)
        picked.clear()
        picked.addAll(fix.hiddenPlaces())
        channelCounts = countChannels()

        val pinned = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        pinned.setBackgroundColor(ThemeUi.color(context, "colorBackgroundPrimary", Color.DKGRAY))
        pinned.addView(commandSearchBox(context, "Search servers and DMs") { show(it) })
        // Under the toolbar, in its app bar, it stays on screen while the page scrolls.
        val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        (headerBar.parent as? AppBarLayout)?.addView(pinned, params) ?: addView(pinned)

        addView(
            ServerPages.note(
                context,
                "The servers and DMs you pick here don't have the Media button above the member list. Tap a server's arrow to " +
                    "pick only some of its channels.",
            ),
        )
        servers = section("Servers")
        dms = section("Direct Messages")
        note = ServerPages.note(context, "").also { addView(it) }
        places = (serverPlaces() + dmPlaces())
            .sortedBy { if (it.id in picked || (it.isServer && channelCounts.containsKey(it.id))) 0 else 1 }
        show("")
    }

    /** Back from a server's channels: only its row can have changed, so the others and the scrolling stay. */
    override fun onResume() {
        super.onResume()
        val (row, guildId) = opened ?: return
        opened = null
        channelCounts = countChannels()
        showCount(row, guildId)
    }

    override fun onDestroyView() {
        list++
        opened = null
        places = emptyList()
        servers = null
        dms = null
        note = null
        fix.refreshOptionsPage()
        super.onDestroyView()
    }

    private fun section(title: String): Section {
        val context = linearLayout.context
        val section = Section(ServerPages.header(context, title), PickRow.card(context))
        addView(section.header)
        addView(section.card)
        return section
    }

    private fun serverPlaces(): List<Place> = StoreStream.getGuildsSorted().orderedGuilds.values.map { server ->
        Place(server.id, server.name, "", IconUtils.getForGuild(server, IconUtils.DEFAULT_ICON, false, ICON_PIXELS), true)
    }

    private fun dmPlaces(): List<Place> {
        val context = linearLayout.context
        val channels = StoreStream.getChannels().getChannelsForGuild(0L).values
            .sortedByDescending { Math.max(it.l(), it.k()) }
        return channels.map { channel ->
            val name = ChannelUtils.d(channel, context, false)
            val username = ChannelUtils.a(channel)?.username ?: ""
            Place(channel.k(), name, if (username == name) "" else username, IconUtils.getForChannel(channel, null), false)
        }
    }

    private fun show(typed: String) {
        val servers = servers ?: return
        val dms = dms ?: return
        val number = ++list
        val rows = ArrayList<Place>()
        var more = false
        for (section in listOf(servers, dms)) {
            val found = places.filter { it.isServer == (section === servers) && it.matches(typed) }
            section.card.removeAllViews()
            val visibility = if (found.isEmpty()) View.GONE else View.VISIBLE
            section.header.visibility = visibility
            section.card.visibility = visibility
            if (found.size > MOST_SHOWN) more = true
            rows.addAll(found.take(MOST_SHOWN))
        }
        note?.text = when {
            rows.isEmpty() -> "Nothing matches your search."
            more -> "Search to find the others."
            else -> ""
        }
        addRows(rows, 0, number)
    }

    /** A few at a time, so that the page opens right away. */
    private fun addRows(rows: List<Place>, from: Int, number: Int) {
        if (number != list) return
        val until = Math.min(from + ROWS_AT_ONCE, rows.size)
        var at = from
        while (at < until) {
            val place = rows[at++]
            val row = rowFor(place)
            row.lineShown = at < rows.size && rows[at].isServer == place.isServer
            (if (place.isServer) servers else dms)?.card?.addView(row.view)
        }
        if (until < rows.size) Utils.mainThread.post { addRows(rows, until, number) }
    }

    private fun rowFor(place: Place): PickRow {
        val row = PickRow(linearLayout.context, place.name, place.detail)
        if (place.isServer) RoundPicture.apply(row.icon) else AvatarShape.applyOrRound(row.icon)
        if (place.icon != null) MGImages.setImage(row.icon, place.icon)
        row.check.visibility = View.VISIBLE
        row.check.isChecked = place.id in picked
        row.view.setOnClickListener {
            if (!picked.remove(place.id)) picked.add(place.id)
            row.check.isChecked = place.id in picked
            fix.saveHiddenPlaces(picked)
        }
        if (place.isServer) {
            showCount(row, place.id)
            addArrow(row, place)
        }
        return row
    }

    /** After the checkbox: opens the server's channels, to pick single ones. */
    private fun addArrow(row: PickRow, place: Place) {
        val context = row.view.context
        val arrow = RoleCards.arrow(context)
        arrow.scaleType = ImageView.ScaleType.CENTER
        arrow.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        arrow.contentDescription = "Pick channels in ${place.name}"
        RoleCards.highlight(arrow)
        arrow.setOnClickListener {
            opened = row to place.id
            Utils.openPageWithProxy(it.context, HiddenChannelsPage(fix, place.id))
        }
        val params = ConstraintLayout.LayoutParams(ThemeUi.dp(context, ARROW_WIDTH), 0)
        params.endToEnd = ConstraintLayout.LayoutParams.PARENT_ID
        params.topToTop = ConstraintLayout.LayoutParams.PARENT_ID
        params.bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID
        (row.view as ConstraintLayout).addView(arrow, params)
        val check = row.check.layoutParams as ViewGroup.MarginLayoutParams
        check.marginEnd = ThemeUi.dp(context, ARROW_WIDTH + 4)
        row.check.layoutParams = check
    }

    /** How many of the server's channels are picked, under its name. */
    private fun showCount(row: PickRow, guildId: Long) {
        val count = channelCounts[guildId] ?: 0
        row.description.text = if (count == 1) "1 channel picked" else "$count channels picked"
        row.description.visibility = if (count == 0) View.GONE else View.VISIBLE
        // The description has the row's bottom padding, so without one the name needs it.
        row.title.setPadding(0, row.title.paddingTop, 0, if (count == 0) ThemeUi.dp(row.view.context, 16) else 0)
    }

    private fun countChannels(): Map<Long, Int> {
        val counts = HashMap<Long, Int>()
        for (id in fix.hiddenChannels()) {
            val guildId = StoreStream.getChannels().getChannel(id)?.let { ChannelWrapper(it).guildId } ?: continue
            counts[guildId] = (counts[guildId] ?: 0) + 1
        }
        return counts
    }

    private companion object {
        const val ROWS_AT_ONCE = 20

        /** In each section; the search looks through all of them. */
        const val MOST_SHOWN = 200
        const val ICON_PIXELS = 64

        /** In dp. */
        const val ARROW_WIDTH = 48
    }
}
