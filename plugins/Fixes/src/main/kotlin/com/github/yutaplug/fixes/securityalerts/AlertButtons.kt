package com.github.yutaplug.fixes.securityalerts

import android.content.Context
import android.view.View
import android.widget.TextView
import com.aliucord.Logger
import com.aliucord.Utils
import com.discord.api.permission.Permission
import com.discord.stores.StoreStream
import com.github.yutaplug.fixes.CaptchaRequests
import com.github.yutaplug.fixes.OpenActivities
import com.github.yutaplug.fixes.channellist.ChannelListParts
import org.json.JSONObject
import java.util.WeakHashMap

/**
 * Newer Discord's buttons under a raid alert, for moderators, on the card's own Actions and Report Issues. Discord sets
 * those two's taps again on every row, but their texts only once, so [putBack] has to.
 */
internal class AlertButtons {
    private val shieldId by lazy { Utils.getResId("blue_shield", "id") }
    private val firstId by lazy { Utils.getResId("actions_button", "id") }
    private val dotId by lazy { Utils.getResId("dot_separator", "id") }
    private val secondId by lazy { Utils.getResId("report_button", "id") }

    /** The buttons with another text, and their own. */
    private val texts = WeakHashMap<TextView, CharSequence>()

    /** For a raid: what to do about it, and marking it as resolved ([resolved] says how it was, once it is). */
    fun showRaid(row: View, guildId: Long, messageId: Long, resolved: String) {
        if (permissions(guildId) and MODERATORS == 0L) return
        show(row, firstId, "Actions") { context ->
            val screen = ChannelListParts.activityOf(context) ?: return@show
            SecurityActionsSheet.of(guildId).show(screen.supportFragmentManager, SecurityActionsSheet.TAG)
        }
        val text = when (resolved) {
            "" -> "Mark as resolved"
            "LEGITIMATE_ACTIVITY" -> "Resolved: No action"
            "DM_SPAM" -> "Resolved: DM spam"
            "JOIN_RAID" -> "Resolved: Join raid"
            else -> "Resolved: Other"
        }
        show(row, secondId, text) { context ->
            val screen = ChannelListParts.activityOf(context) ?: return@show
            ResolveAlertSheet.of(guildId, messageId).show(screen.supportFragmentManager, ResolveAlertSheet.TAG)
        }
        row.findViewById<View>(shieldId)?.visibility = View.VISIBLE
        row.findViewById<View>(dotId)?.visibility = View.VISIBLE
    }

    /** For a mention raid, during which Discord blocks some messages. */
    fun showMentionRaid(row: View, guildId: Long) {
        if (permissions(guildId) and MANAGERS == 0L) return
        show(row, firstId, "Remove Restrictions") {
            val path = "/guilds/$guildId/auto-moderation/clear-mention-raid"
            CaptchaRequests.send({ OpenActivities.front() }, logger, path, "POST", JSONObject()) { response, problem ->
                Utils.showToast(if (response != null) "Restrictions removed" else problem ?: "Couldn't remove them", response == null)
            }
        }
        row.findViewById<View>(shieldId)?.visibility = View.VISIBLE
    }

    /** Gives [row]'s buttons their own texts back. */
    fun putBack(row: View) {
        if (texts.isEmpty()) return
        for (id in intArrayOf(firstId, secondId)) {
            val button = row.findViewById<TextView>(id) ?: continue
            texts.remove(button)?.let { button.text = it }
        }
    }

    fun stop() {
        for ((button, text) in ArrayList(texts.entries)) button.text = text
        texts.clear()
    }

    private fun show(row: View, id: Int, text: String, tapped: (Context) -> Unit) {
        val button = row.findViewById<TextView>(id) ?: return
        if (!texts.containsKey(button)) texts[button] = button.text.toString()
        button.text = text
        button.visibility = View.VISIBLE
        button.setOnClickListener { tapped(it.context) }
    }

    private fun permissions(guildId: Long): Long = StoreStream.getPermissions().guildPermissions[guildId] ?: 0L

    private companion object {
        val logger = Logger("Fixes/SecurityAlerts")
        const val MANAGERS = Permission.ADMINISTRATOR or Permission.MANAGE_GUILD

        /** Who newer Discord shows a raid's buttons to. */
        const val MODERATORS = MANAGERS or Permission.BAN_MEMBERS or Permission.KICK_MEMBERS or Permission.MODERATE_MEMBERS
    }
}
