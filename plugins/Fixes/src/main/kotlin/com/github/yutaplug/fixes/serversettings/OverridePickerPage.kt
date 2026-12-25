package com.github.yutaplug.fixes.serversettings

import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.fragments.SettingsPage
import com.aliucord.utils.ReflectUtils
import com.aliucord.utils.RxUtils.subscribe
import com.discord.api.role.GuildRole
import com.discord.stores.StoreStream
import com.discord.utilities.guilds.RoleUtils
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.github.yutaplug.fixes.onboarding.PickRow
import com.github.yutaplug.fixes.onboarding.ServerChannels
import com.github.yutaplug.fixes.serverlinks.ServerPages
import com.github.yutaplug.fixes.updater.UpdaterUi
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.button.MaterialButton
import rx.Subscription
import java.util.Locale

/**
 * Picks channels, or roles and members, to add to an [OverrideEditor], which starts by allowing them. Members Discord
 * hasn't loaded are searched for on the server while typing. Leaves out what's in [taken], and takes at most [room].
 */
internal class OverridePickerPage(
    private val guildId: Long,
    private val channels: Boolean,
    private val taken: Set<String>,
    private val room: Int,
    private val onPicked: (List<CommandOverride>) -> Unit,
) : SettingsPage() {
    private class Choice(val id: Long, val type: Int, val name: String, val detail: String) {
        val key = CommandRules.key(id, type)
    }

    private val logger = Logger("Fixes/ServerSettingsFix")
    private val targets = CommandTargets(guildId)
    private var open = false
    private var query = ""
    private val picked = LinkedHashMap<String, CommandOverride>()
    private var addButton: MaterialButton? = null
    private var card: LinearLayout? = null
    private var note: TextView? = null

    /** What's on screen, and a number that goes up with each new list, so an older one stops adding rows. */
    private var shown: List<String> = emptyList()
    private var list = 0
    private var members: Subscription? = null
    private val searchLater = Runnable { askForMembers() }
    private val refreshLater = Runnable { refresh() }

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        open = true
        val context = linearLayout.context
        ServerPages.prepare(linearLayout)
        setActionBarTitle(if (channels) "Add channels" else "Add roles or members")
        StoreStream.getGuilds().getGuild(guildId)?.name?.let { setActionBarSubtitle(it) }

        val pinned = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        pinned.setBackgroundColor(ThemeUi.color(context, "colorBackgroundPrimary", Color.DKGRAY))
        pinned.addView(
            commandSearchBox(context, if (channels) "Search channels" else "Search roles and members") { typed ->
                query = typed.removePrefix(if (channels) "#" else "@")
                refresh()
                if (!channels) {
                    Utils.mainThread.removeCallbacks(searchLater)
                    Utils.mainThread.postDelayed(searchLater, SEARCH_DELAY_MS)
                }
            },
        )
        val add = UpdaterUi.button(context, "", UpdaterUi.Kind.PRIMARY) { finish() }
        val side = ThemeUi.dp(context, 12)
        pinned.addView(
            add,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ThemeUi.dp(context, 44))
                .apply { setMargins(side, 0, side, ThemeUi.dp(context, 8)) },
        )
        addButton = add
        // Under the toolbar, in its app bar, it stays on screen while the page scrolls.
        val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        (headerBar.parent as? AppBarLayout)?.addView(pinned, params) ?: addView(pinned)

        card = PickRow.card(context).also { addView(it) }
        note = ServerPages.note(context, "").also { addView(it) }
        showCount()
        refresh()
        if (!channels) {
            members = StoreStream.getGuilds().observeComputed(guildId).subscribe {
                // Members can come in many small groups.
                Utils.mainThread.removeCallbacks(refreshLater)
                Utils.mainThread.postDelayed(refreshLater, REFRESH_DELAY_MS)
            }
            askForMembers()
        }
    }

    override fun onDestroyView() {
        open = false
        members?.unsubscribe()
        members = null
        Utils.mainThread.removeCallbacks(searchLater)
        Utils.mainThread.removeCallbacks(refreshLater)
        card = null
        note = null
        addButton = null
        super.onDestroyView()
    }

    private fun finish() {
        onPicked(ArrayList(picked.values))
        ChannelListParts.activityOf(linearLayout.context)?.finish()
    }

    private fun showCount() {
        addButton?.text = if (picked.isEmpty()) "Add" else "Add (${picked.size})"
        addButton?.isEnabled = picked.isNotEmpty()
    }

    /** Discord sends the members whose names start with what's typed. */
    private fun askForMembers() {
        try {
            StoreStream.getGatewaySocket().requestGuildMembers(guildId, query, null, MOST_SHOWN)
        } catch (e: Throwable) {
            logger.warn("Couldn't search for members: $e")
        }
    }

    // region the list

    /** Finds what matches in the background, as a big server can have thousands of loaded members. */
    private fun refresh() {
        if (!open) return
        val number = ++list
        val typed = query
        Utils.threadPool.execute {
            val found = try {
                if (channels) channelChoices(typed) else roleChoices(typed) + memberChoices(typed)
            } catch (e: Throwable) {
                logger.error("Couldn't list what can be added", e)
                emptyList<Choice>()
            }
            Utils.mainThread.post { if (open && number == list) show(found, number) }
        }
    }

    private fun matches(typed: String, vararg names: String) =
        typed.isEmpty() || names.any { it.lowercase(Locale.ROOT).contains(typed) }

    private fun channelChoices(typed: String): List<Choice> {
        val all = ArrayList<Choice>()
        fun add(id: Long) {
            val name = targets.nameOf(id, CommandRules.CHANNEL) ?: return
            if (CommandRules.key(id, CommandRules.CHANNEL) in taken || !matches(typed, name)) return
            all.add(Choice(id, CommandRules.CHANNEL, name, targets.detailOf(id, CommandRules.CHANNEL)))
        }
        add(CommandRules.allChannels(guildId))
        for (group in ServerChannels.groupsOf(guildId)) for (channel in group.channels) add(channel.k())
        return all
    }

    private fun roleChoices(typed: String): List<Choice> =
        targets.roles().values
            .filter { !isBotsOwn(it) && CommandRules.key(it.a(), CommandRules.ROLE) !in taken }
            .sortedWith(Comparator { a, b -> if (a.a() == guildId) -1 else if (b.a() == guildId) 1 else RoleUtils.getROLE_COMPARATOR().compare(a, b) })
            .map { Choice(it.a(), CommandRules.ROLE, targets.nameOf(it.a(), CommandRules.ROLE) ?: "", "") }
            .filter { matches(typed, it.name) }

    private fun memberChoices(typed: String): List<Choice> {
        val users = StoreStream.getUsers().users
        val found = ArrayList<Choice>()
        for (id in (StoreStream.getGuilds().members[guildId] ?: return found).keys) {
            val user = users[id] ?: continue
            if (user.isBot || CommandRules.key(id, CommandRules.USER) in taken) continue
            val name = targets.nameOf(user)
            if (matches(typed, name, user.username) || id.toString() == typed) found.add(Choice(id, CommandRules.USER, name, user.username))
        }
        found.sortWith(Comparator { a, b -> a.name.compareTo(b.name, true) })
        return found
    }

    /** Whether it's the role a bot got when it was added. */
    private fun isBotsOwn(role: GuildRole): Boolean {
        val tags = role.j()
        if (!role.e() || tags == null) return false
        return try {
            ReflectUtils.getField(tags, "botId") != null
        } catch (_: Throwable) {
            false
        }
    }

    private fun show(found: List<Choice>, number: Int) {
        val card = card ?: return
        val some = if (found.size > MOST_SHOWN) found.subList(0, MOST_SHOWN) else found
        note?.text = when {
            found.isEmpty() -> if (query.isEmpty()) "There's nothing left to add." else "Nothing matches your search."
            found.size > MOST_SHOWN -> "There are more. Search to find them."
            channels -> ""
            else -> "Search to find members who aren't listed."
        }
        val keys = some.map { it.key }
        // New members often change nothing here.
        if (keys == shown && card.childCount == keys.size) return
        shown = keys
        card.removeAllViews()
        card.visibility = if (some.isEmpty()) View.GONE else View.VISIBLE
        addRows(card, some, 0, number)
    }

    private fun addRows(card: LinearLayout, choices: List<Choice>, from: Int, number: Int) {
        if (!open || number != list) return
        val until = Math.min(from + ROWS_AT_ONCE, choices.size)
        var at = from
        while (at < until) {
            val row = choiceRow(choices[at])
            row.lineShown = at < choices.size - 1
            card.addView(row.view)
            at++
        }
        if (until < choices.size) Utils.mainThread.post { addRows(card, choices, until, number) }
    }

    private fun choiceRow(choice: Choice): PickRow {
        val row = PickRow(linearLayout.context, choice.name, if (choice.detail == choice.name) "" else choice.detail)
        targets.showIcon(row.icon, choice.id, choice.type)
        row.check.isChecked = choice.key in picked
        val problem = targets.cantAdd(choice.id, choice.type)
        CommandTargets.fade(problem != null, row.icon, row.title, row.description, row.check)
        row.view.setOnClickListener {
            when {
                problem != null -> Utils.showToast(problem)
                picked.remove(choice.key) != null -> {}
                picked.size >= room -> Utils.showToast("You can't add more, ${CommandRules.MOST} is the most Discord allows")
                else -> picked[choice.key] = CommandOverride(choice.id, choice.type, true)
            }
            row.check.isChecked = choice.key in picked
            showCount()
        }
        return row
    }

    // endregion

    private companion object {
        const val MOST_SHOWN = 100
        const val ROWS_AT_ONCE = 20
        const val SEARCH_DELAY_MS = 500L
        const val REFRESH_DELAY_MS = 300L
    }
}
