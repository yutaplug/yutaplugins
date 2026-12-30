package com.github.yutaplug.fixes.newserversettings.roles

import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.fragments.SettingsPage
import com.aliucord.utils.RxUtils.subscribe
import com.discord.api.role.GuildRole
import com.discord.models.member.GuildMember
import com.discord.stores.StoreStream
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.onboarding.PickRow
import com.github.yutaplug.fixes.serverlinks.ServerPages
import com.github.yutaplug.fixes.serversettings.CommandRules
import com.github.yutaplug.fixes.serversettings.CommandTargets
import com.github.yutaplug.fixes.serversettings.commandSearchBox
import com.github.yutaplug.fixes.updater.UpdaterUi
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.button.MaterialButton
import rx.Subscription
import java.util.Locale

/**
 * A list of a server's members to search in, for a role. It shows the ones Discord has loaded, and follows them. While
 * you type, Discord is asked for the others.
 */
internal abstract class MemberListPage(protected val guildId: Long, protected val roleId: Long) : SettingsPage() {
    protected class Person(val id: Long, val name: String, val username: String)

    protected val logger = Logger("Fixes/NewServerSettings")
    protected val targets = CommandTargets(guildId)
    protected var open = false
        private set
    protected var query = ""
        private set
    private var card: LinearLayout? = null

    /** How many rows of [card] stay: [firstRow]. */
    private var kept = 0
    private var note: TextView? = null
    private var members: Subscription? = null

    /** What's on screen, and a number that goes up with each new list, so an older one stops adding rows. */
    private var shown: List<Long> = emptyList()
    private var list = 0
    private val searchLater = Runnable { ask() }
    private val refreshLater = Runnable { refresh() }

    protected val role: GuildRole? get() = targets.roles()[roleId]

    protected abstract val titleText: String
    protected abstract val subtitleText: String

    /** Whether [member] is one for this list. In the background. */
    protected abstract fun belongs(member: GuildMember): Boolean

    protected abstract fun row(person: Person): PickRow

    /** What's under the list when [found] people are in it. */
    protected abstract fun noteFor(found: Int, more: Boolean): String

    /** The button above the list, if it has one. */
    protected open fun button(): MaterialButton? = null

    /** A row that stays above the people, if there is one. */
    protected open fun firstRow(): PickRow? = null

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        open = true
        query = ""
        val context = linearLayout.context
        ServerPages.prepare(linearLayout)
        setActionBarTitle(titleText)
        setActionBarSubtitle(subtitleText)

        val pinned = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        pinned.setBackgroundColor(ThemeUi.color(context, "colorBackgroundPrimary", Color.DKGRAY))
        pinned.addView(
            commandSearchBox(context, StoredWords.of(context, "role_add_members_search", "Search members")) { typed ->
                query = typed.removePrefix("@")
                refresh()
                Utils.mainThread.removeCallbacks(searchLater)
                Utils.mainThread.postDelayed(searchLater, SEARCH_DELAY_MS)
            },
        )
        val side = ThemeUi.dp(context, 12)
        button()?.let { made ->
            pinned.addView(
                made,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ThemeUi.dp(context, 44))
                    .apply { setMargins(side, 0, side, ThemeUi.dp(context, 8)) },
            )
        }
        // Under the toolbar, in its app bar, it stays on screen while the page scrolls.
        val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        (headerBar.parent as? AppBarLayout)?.addView(pinned, params) ?: addView(pinned)

        val rows = RoleCards.card(context, LINE_START)
        firstRow()?.let { rows.addView(it.view) }
        kept = rows.childCount
        rows.visibility = if (kept == 0) View.GONE else View.VISIBLE
        addView(rows)
        card = rows
        note = ServerPages.note(context, "Loading members…").also { addView(it) }
        shown = emptyList()
        members = StoreStream.getGuilds().observeComputed(guildId).subscribe {
            // Members can come in many small groups.
            Utils.mainThread.removeCallbacks(refreshLater)
            Utils.mainThread.postDelayed(refreshLater, REFRESH_DELAY_MS)
        }
        ask()
    }

    override fun onDestroyView() {
        open = false
        members?.unsubscribe()
        members = null
        Utils.mainThread.removeCallbacks(searchLater)
        Utils.mainThread.removeCallbacks(refreshLater)
        card = null
        note = null
        super.onDestroyView()
    }

    /** Has Discord send the members whose names start with what's typed. */
    protected open fun ask() {
        try {
            StoreStream.getGatewaySocket().requestGuildMembers(guildId, query, null, MOST_SHOWN)
        } catch (e: Throwable) {
            logger.warn("Couldn't search for members: $e")
        }
    }

    /** Finds who belongs in the list in the background, as a big server can have thousands of loaded members. */
    protected fun refresh() {
        if (!open) return
        val number = ++list
        val typed = query
        Utils.threadPool.execute {
            val found = try {
                find(typed)
            } catch (e: Throwable) {
                logger.error("Couldn't list a role's members", e)
                emptyList<Person>()
            }
            Utils.mainThread.post { if (open && number == list) show(found, number) }
        }
    }

    private fun find(typed: String): List<Person> {
        val users = StoreStream.getUsers().users
        val found = ArrayList<Person>()
        for ((id, member) in StoreStream.getGuilds().members[guildId] ?: return found) {
            if (!belongs(member)) continue
            val user = users[id] ?: continue
            val person = Person(id, targets.nameOf(user), user.username)
            if (matches(person, typed)) found.add(person)
        }
        found.sortWith(Comparator { a, b -> a.name.compareTo(b.name, true) })
        return found
    }

    private fun matches(person: Person, typed: String) = typed.isEmpty() ||
        person.name.lowercase(Locale.ROOT).contains(typed) ||
        person.username.lowercase(Locale.ROOT).contains(typed) ||
        person.id.toString() == typed

    private fun show(found: List<Person>, number: Int) {
        val card = card ?: return
        val more = found.size > MOST_SHOWN
        val some = if (more) found.subList(0, MOST_SHOWN) else found
        note?.text = noteFor(found.size, more)
        val ids = some.map { it.id }
        // Newly loaded members often change nothing here.
        if (ids == shown && card.childCount == kept + ids.size) return
        shown = ids
        card.removeViews(kept, card.childCount - kept)
        card.visibility = if (kept == 0 && some.isEmpty()) View.GONE else View.VISIBLE
        addRows(card, some, 0, number)
    }

    private fun addRows(card: LinearLayout, people: List<Person>, from: Int, number: Int) {
        if (!open || number != list) return
        val until = Math.min(from + ROWS_AT_ONCE, people.size)
        var at = from
        while (at < until) {
            val row = row(people[at])
            targets.showIcon(row.icon, people[at].id, CommandRules.USER)
            card.addView(row.view)
            at++
        }
        if (until < people.size) Utils.mainThread.post { addRows(card, people, until, number) }
    }

    protected fun plainRow(person: Person) =
        PickRow(linearLayout.context, person.name, if (person.username == person.name) "" else person.username)

    protected fun primaryButton(title: String, onClick: () -> Unit) =
        UpdaterUi.button(linearLayout.context, title, UpdaterUi.Kind.PRIMARY) { onClick() }

    protected companion object {
        const val MOST_SHOWN = 100

        /** Where the names start: after the picture and the space around it. */
        private const val LINE_START = 56
        private const val ROWS_AT_ONCE = 20
        private const val SEARCH_DELAY_MS = 500L
        private const val REFRESH_DELAY_MS = 300L
    }
}
