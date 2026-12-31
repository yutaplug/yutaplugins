package com.github.yutaplug.fixes.showperms

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import com.aliucord.fragments.SettingsPage
import com.github.yutaplug.fixes.newserversettings.roles.RoleCards
import com.github.yutaplug.fixes.onboarding.PickRow
import com.github.yutaplug.fixes.serverlinks.ServerPages
import com.github.yutaplug.fixes.serversettings.CommandRules

/**
 * What one role or member can do in a channel or category: each permission that counts there with a check or a cross,
 * and whether that's the channel's doing.
 */
internal class TargetPermissionsPage(
    private val guildId: Long,
    private val channelId: Long,
    private val targetId: Long,
    private val type: Int,
    private val name: String,
    private val channelName: String,
) : SettingsPage() {
    /** What the page is about: [here] and [inServer] are null for a member whose roles aren't known. */
    private class Given(val here: Long?, val inServer: Long?, val change: PermissionList.Change)

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        ServerPages.prepare(linearLayout)
        setActionBarTitle(name)
        setActionBarSubtitle(channelName)
        val context = linearLayout.context
        val rights = ChannelRights.of(guildId, channelId)
        if (rights == null) {
            linearLayout.addView(ServerPages.note(context, "This channel doesn't exist anymore."))
            return
        }
        val isRole = type == CommandRules.ROLE
        val given = Given(
            if (isRole) rights.ofRole(targetId) else rights.ofMember(targetId),
            if (isRole) rights.ofRoleInServer(targetId) else rights.ofMemberInServer(targetId),
            rights.changeFor(targetId),
        )
        val what = if (rights.isCategory) "category" else "channel"
        noteFor(given, what, !isRole && rights.isTimedOut(targetId))
            ?.let { linearLayout.addView(ServerPages.note(context, it)) }
        addParts(context, given, PermissionList.placeOf(rights.type), what)
    }

    private fun noteFor(given: Given, what: String, isTimedOut: Boolean): String? {
        val here = given.here
        return when {
            here == null ->
                "Their roles aren't known: they left the server or aren't loaded yet. This is only what the $what sets for them."
            here and PermissionList.ADMINISTRATOR != 0L ->
                "Administrators and the server's owner can do everything in every channel."
            isTimedOut -> "Timed out: until that ends, only seeing channels and reading messages works."
            here and PermissionList.VIEW_CHANNEL == 0L -> "Without seeing this $what, the other permissions don't do anything here."
            else -> null
        }
    }

    private fun addParts(context: Context, given: Given, place: Int, what: String) {
        var card: LinearLayout? = null
        var part: NamedPermission.Part? = null
        for (one in PermissionList.all) {
            if (one.places and place == 0) continue
            val isSet = (given.change.allowed or given.change.denied) and one.value != 0L
            val can = if (given.here != null) given.here and one.value != 0L else given.change.allowed and one.value != 0L
            if (given.here == null && !isSet) continue
            if (one.rare && !isSet && !can) continue
            if (card == null || one.part != part) {
                part = one.part
                linearLayout.addView(ChannelPermissionsPage.cardHeader(context, one.part.titleIn(context)))
                card = RoleCards.card(context, LINE_START)
                linearLayout.addView(card)
            }
            card.addView(row(context, one, can, reasonFor(one, given, can, what)))
        }
    }

    /** Why it's so when that's not from their roles in the server, or an empty text. */
    private fun reasonFor(one: NamedPermission, given: Given, can: Boolean, what: String): String {
        // The channel can't change anything for an admin.
        if (given.here != null && given.here and PermissionList.ADMINISTRATOR != 0L) return ""
        val wasSet = (given.change.allowed or given.change.denied) and one.value != 0L
        val changed = given.inServer != null && (given.inServer and one.value != 0L) != can
        return when {
            !wasSet && !changed -> ""
            can -> "Allowed by this $what"
            else -> "Denied by this $what"
        }
    }

    private fun row(context: Context, one: NamedPermission, can: Boolean, reason: String): View {
        val row = PickRow(context, one.nameIn(context, true), reason)
        row.icon.setImageDrawable(
            if (can) PickRow.discordIcon(context, "ic_check_green_24dp", GREEN) else PickRow.discordIcon(context, "ic_x_red_24dp", RED),
        )
        row.icon.contentDescription = if (can) "Allowed" else "Not allowed"
        row.check.visibility = View.INVISIBLE
        return row.view
    }

    private companion object {
        const val LINE_START = 56

        /** Those icons' own colors, Discord's green and red. */
        const val GREEN = 0xFF3BA55C.toInt()
        const val RED = 0xFFED4245.toInt()
    }
}
