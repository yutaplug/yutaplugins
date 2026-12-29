package com.github.yutaplug.fixes.securityalerts

import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import com.aliucord.Http
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.fragments.SelectDialog
import com.aliucord.widgets.BottomSheet
import com.discord.api.permission.Permission
import com.discord.stores.StoreStream
import com.discord.views.CheckedSetting
import com.github.yutaplug.fixes.CaptchaRequests
import com.github.yutaplug.fixes.FixOptionsPage
import com.github.yutaplug.fixes.OpenActivities
import com.github.yutaplug.fixes.voice.SheetRows
import com.google.android.material.bottomsheet.BottomSheetBehavior
import org.json.JSONObject

/**
 * Newer Discord's Security Actions: pauses a server's invites, its members' DMs to each other, or both, for some hours.
 * What's paused now is asked for first, since saving always sets both.
 */
internal class SecurityActionsSheet : BottomSheet() {
    private var hours = 2
    private var invites = false
    private var dms = false

    override fun onViewCreated(view: View, bundle: Bundle?) {
        super.onViewCreated(view, bundle)
        setBottomSheetCollapsedStateDisabled()
        setBottomSheetState(BottomSheetBehavior.STATE_EXPANDED)
        addView(SheetRows.header(requireContext(), "Security Actions"))
        val loading = FixOptionsPage.makeSubtext(requireContext(), "Loading…")
        addView(loading)
        val guildId = requireArguments().getLong(GUILD)
        Utils.threadPool.execute {
            val server = try {
                load(guildId)
            } catch (e: Throwable) {
                logger.error("Couldn't load the security actions of $guildId", e)
                null
            }
            Utils.mainThread.post {
                if (this.view == null) return@post
                if (server == null) {
                    loading.text = "Couldn't load what's paused right now. Try again later."
                    return@post
                }
                loading.visibility = View.GONE
                show(guildId, server)
            }
        }
    }

    private fun show(guildId: Long, server: JSONObject) {
        val context = requireContext()
        val now = System.currentTimeMillis()
        val data = server.optJSONObject("incidents_data")
        fun paused(key: String) =
            data != null && !data.isNull(key) && (AlertTime.millis(data.optString(key)) ?: 0L) > now
        val invitesOff = hasFeature(server, "INVITES_DISABLED")
        invites = paused("invites_disabled_until") || invitesOff
        dms = paused("dms_disabled_until")
        val wasOn = invites || dms
        data?.optInt("lockdown_duration_hours")?.let { if (HOURS.contains(it)) hours = it }

        val (row, value) = FixOptionsPage.makeValueRow(context, "Select a time") { shown ->
            SelectDialog().apply {
                title = "Select a time"
                items = Array(HOURS.size) { label(HOURS[it]) }
                onResultListener = { which ->
                    hours = HOURS[which]
                    shown.text = label(hours)
                }
            }.show(parentFragmentManager, "FixesSecurityTime")
        }
        value.text = label(hours)
        row.layoutParams = LinearLayout.LayoutParams(-1, -2)
        addView(row)

        val about = "Temporarily stop new members from joining this server via invite or vanity links."
        val inviteRow = Utils.createCheckedSetting(
            context,
            CheckedSetting.ViewType.SWITCH,
            "Pause Invites",
            if (invitesOff) "$about\n\nInvites to this server are currently permanently disabled." else about,
        )
        inviteRow.isChecked = invites
        inviteRow.setOnCheckedListener { on -> invites = on }
        val mine = StoreStream.getPermissions().guildPermissions[guildId] ?: 0L
        if (invitesOff && mine and (Permission.MANAGE_GUILD or Permission.ADMINISTRATOR) == 0L) {
            inviteRow.c("You need the Manage Server permission to change this.")
        }
        addView(inviteRow)

        val dmRow = Utils.createCheckedSetting(
            context,
            CheckedSetting.ViewType.SWITCH,
            "Pause DMs",
            "Temporarily stop new direct messages from being sent between members in your server. Friends can still DM " +
                "each other, moderators can still DM members and your Apps can still DM members.",
        )
        dmRow.isChecked = dms
        dmRow.setOnCheckedListener { on -> dms = on }
        addView(dmRow)

        addView(
            SheetRows.button(context, "Save") {
                if (!wasOn && !invites && !dms) Utils.showToast("Pick what to pause first") else save(guildId)
            },
        )
    }

    private fun save(guildId: Long) {
        val any = invites || dms
        val until = AlertTime.write(System.currentTimeMillis() + hours * 3_600_000L)
        val body = JSONObject()
            .put("invites_disabled_until", if (invites) until else JSONObject.NULL)
            .put("dms_disabled_until", if (dms) until else JSONObject.NULL)
            .put("lockdown_duration_hours", if (any) hours else JSONObject.NULL)
        val done = if (any) "Security actions are on for ${label(hours)}" else "Security actions are off"
        dismissAllowingStateLoss()
        CaptchaRequests.send({ OpenActivities.front() }, logger, "/guilds/$guildId/incident-actions", "PUT", body) { response, problem ->
            Utils.showToast(if (response != null) done else problem ?: "Couldn't change the security actions", response == null)
        }
    }

    companion object {
        const val TAG = "FixesSecurityActions"
        private const val GUILD = "guild_id"

        /** The durations newer Discord offers, in hours. */
        private val HOURS = intArrayOf(1, 2, 4, 6, 12, 24)
        private val logger = Logger("Fixes/SecurityAlerts")

        fun of(guildId: Long) = SecurityActionsSheet().apply { arguments = Bundle().apply { putLong(GUILD, guildId) } }

        private fun label(hours: Int) = if (hours == 1) "1 hour" else "$hours hours"

        private fun load(guildId: Long): JSONObject =
            Http.Request.newDiscordRNRequest("/guilds/$guildId", "GET").use { request ->
                val response = request.setRequestTimeout(15_000).execute()
                if (!response.ok()) throw IllegalStateException("HTTP ${response.statusCode}")
                JSONObject(response.text())
            }

        private fun hasFeature(server: JSONObject, name: String): Boolean {
            val features = server.optJSONArray("features") ?: return false
            var i = 0
            while (i < features.length()) if (features.optString(i++) == name) return true
            return false
        }
    }
}
