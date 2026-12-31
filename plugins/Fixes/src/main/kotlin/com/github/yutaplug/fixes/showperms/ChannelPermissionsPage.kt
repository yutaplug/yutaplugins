package com.github.yutaplug.fixes.showperms

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.fragments.SettingsPage
import com.aliucord.utils.RxUtils.subscribe
import com.discord.stores.StoreStream
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.newserversettings.roles.RoleCards
import com.github.yutaplug.fixes.newserversettings.roles.StoredWords
import com.github.yutaplug.fixes.onboarding.PickRow
import com.github.yutaplug.fixes.serverlinks.ServerPages
import com.github.yutaplug.fixes.serversettings.CommandRules
import com.github.yutaplug.fixes.serversettings.CommandTargets
import rx.Subscription

/**
 * Who has permissions of their own in a channel or category: you, everyone, and the roles and members it changes
 * something for. Each opens its [TargetPermissionsPage].
 */
internal class ChannelPermissionsPage(private val guildId: Long, private val channelId: Long) : SettingsPage() {
    private val logger = Logger("Fixes/ShowPerms")
    private val targets = CommandTargets(guildId)

    /** The members whose names aren't loaded yet. They're followed until all are. */
    private var missing: List<Long> = emptyList()
    private var following: Subscription? = null
    private val showAgain = Runnable { if (following != null) showNewMembers() }

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        ServerPages.prepare(linearLayout)
        setActionBarTitle(StoredWords.of(linearLayout.context, "permissions", "Permissions"))
        show()
        if (missing.isNotEmpty()) follow()
    }

    override fun onDestroyView() {
        stopFollowing()
        super.onDestroyView()
    }

    private fun show() {
        val context = linearLayout.context
        linearLayout.removeAllViews()
        val rights = ChannelRights.of(guildId, channelId)
        if (rights == null) {
            linearLayout.addView(ServerPages.note(context, "This channel doesn't exist anymore."))
            return
        }
        setActionBarSubtitle(rights.name)
        val me = StoreStream.getUsers().me.id
        linearLayout.addView(card(context) { addRow(it, rights, me, CommandRules.USER, "You", "What you can do here") })

        linearLayout.addView(cardHeader(context, StoredWords.of(context, "roles", "Roles")))
        linearLayout.addView(
            card(context) { card ->
                addRow(card, rights, guildId, CommandRules.ROLE, "@everyone", summary(rights, guildId))
                for (id in rights.changedRoles) {
                    addRow(card, rights, id, CommandRules.ROLE, targets.nameOf(id, CommandRules.ROLE) ?: continue, summary(rights, id))
                }
            },
        )
        missing = rights.changedMembers.filter { targets.nameOf(it, CommandRules.USER) == null || rights.ofMember(it) == null }
        if (rights.changedMembers.isNotEmpty()) {
            linearLayout.addView(cardHeader(context, StoredWords.of(context, "members", "Members")))
            linearLayout.addView(
                card(context) { card ->
                    for (id in rights.changedMembers) {
                        val name = targets.nameOf(id, CommandRules.USER) ?: "Unknown member ($id)"
                        addRow(card, rights, id, CommandRules.USER, name, summary(rights, id))
                    }
                },
            )
        }
        val what = if (rights.isCategory) "category" else "channel"
        linearLayout.addView(ServerPages.note(context, "Roles and members this $what changes nothing for aren't listed."))
    }

    private fun card(context: Context, fill: (LinearLayout) -> Unit) = RoleCards.card(context, LINE_START).also(fill)

    private fun addRow(card: LinearLayout, rights: ChannelRights, id: Long, type: Int, name: String, text: String) {
        val row = PickRow(card.context, name, text)
        targets.showIcon(row.icon, id, type)
        RoleCards.putAtEnd(row, RoleCards.arrow(card.context))
        val title = rights.name
        row.view.setOnClickListener {
            Utils.openPageWithProxy(it.context, TargetPermissionsPage(guildId, channelId, id, type, name, title))
        }
        card.addView(row.view)
    }

    /** "3 allowed, 1 denied" */
    private fun summary(rights: ChannelRights, id: Long): String {
        val change = rights.changeFor(id)
        val allowed = java.lang.Long.bitCount(change.allowed)
        val denied = java.lang.Long.bitCount(change.denied)
        return when {
            allowed == 0 && denied == 0 -> "Same as in the server"
            denied == 0 -> "$allowed allowed"
            allowed == 0 -> "$denied denied"
            else -> "$allowed allowed, $denied denied"
        }
    }

    private fun follow() {
        try {
            StoreStream.getGatewaySocket().requestGuildMembers(guildId, null, missing.take(MOST_ASKED), null)
        } catch (e: Throwable) {
            logger.warn("Couldn't ask for members: $e")
            return
        }
        following = StoreStream.getGuilds().observeComputed(guildId).subscribe {
            // Members can come in many small groups.
            Utils.mainThread.removeCallbacks(showAgain)
            Utils.mainThread.postDelayed(showAgain, WAIT_MS)
        }
    }

    private fun stopFollowing() {
        following?.unsubscribe()
        following = null
        Utils.mainThread.removeCallbacks(showAgain)
    }

    /** Only makes the page again when someone on it was loaded: other members change all the time. */
    private fun showNewMembers() {
        val users = StoreStream.getUsers().users
        val guilds = StoreStream.getGuilds()
        if (missing.none { users.containsKey(it) && guilds.getMember(guildId, it) != null }) return
        show()
        if (missing.isEmpty()) stopFollowing()
    }

    companion object {
        /** Where the names start: after the picture and the space around it. */
        private const val LINE_START = 56
        private const val WAIT_MS = 300L

        /** How many members Discord lets an app ask for at once. */
        private const val MOST_ASKED = 100

        /** A header over one of [RoleCards]' cards. */
        fun cardHeader(context: Context, title: String): TextView = ServerPages.header(context, title).apply {
            val side = ThemeUi.dp(context, RoleCards.SIDE)
            setPadding(side, paddingTop, side, paddingBottom)
        }
    }
}
