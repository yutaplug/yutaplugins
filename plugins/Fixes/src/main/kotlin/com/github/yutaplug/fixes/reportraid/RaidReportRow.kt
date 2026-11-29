package com.github.yutaplug.fixes.reportraid

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.api.guild.GuildFeature
import com.discord.api.permission.Permission
import com.discord.stores.StoreStream
import com.discord.widgets.guilds.profile.WidgetGuildProfileSheet
import com.discord.widgets.guilds.profile.WidgetGuildProfileSheetViewModel
import com.github.yutaplug.fixes.Fix

/**
 * Newer Discord's "Report Raid" in the server menu (red, above Leave Server): in Community servers, for members who
 * can ban, kick, time out or manage the server. It opens [RaidReportScreen].
 */
internal class RaidReportRow :
    Fix(
        "ReportRaid",
        "Report Raid",
        "Adds Report Raid to the server menu of Community servers you moderate, like on newer Discord, to tell " +
            "Discord that your server is being raided.",
    ) {
    /** Marks the row this fix added to a sheet. */
    private val rowTag = Any()

    override fun start(context: Context) {
        patcher.patch(
            WidgetGuildProfileSheet::class.java.getDeclaredMethod(
                "configureGuildActions",
                java.lang.Long.TYPE,
                java.lang.Long.TYPE,
                WidgetGuildProfileSheetViewModel.Actions::class.java,
            ),
            Hook { call ->
                val menu = call.thisObject as WidgetGuildProfileSheet
                val server = call.args[0] as Long
                val reportRow = row(menu) ?: return@Hook
                val allowed = canReport(server)
                reportRow.visibility = if (allowed) View.VISIBLE else View.GONE
                reportRow.setOnClickListener { tapped ->
                    menu.dismiss()
                    Utils.openPageWithProxy(tapped.context, RaidReportScreen.of(server))
                }
            },
        )
    }

    /** Open menus keep the row until they close. */
    override fun stop(context: Context) {}

    /** The menu's Report Raid row: a copy of its own Leave Server row, put above it the first time. */
    private fun row(sheet: WidgetGuildProfileSheet): TextView? {
        val leaveId = Utils.getResId("guild_profile_sheet_leave_server", "id")
        val leave = sheet.view?.findViewById<View>(leaveId) ?: return null
        val rows = leave.parent as? ViewGroup ?: return null
        rows.findViewWithTag<TextView>(rowTag)?.let { return it }
        val layout = LayoutInflater.from(rows.context).inflate(Utils.getResId("widget_guild_profile_actions", "layout"), rows, false)
        val row = layout.findViewById<TextView>(leaveId) ?: return null
        (row.parent as ViewGroup).removeView(row)
        row.id = View.generateViewId()
        row.tag = rowTag
        row.text = "Report Raid"
        rows.addView(row, rows.indexOfChild(leave))
        return row
    }

    companion object {
        private const val MODERATION = Permission.ADMINISTRATOR or Permission.MANAGE_GUILD or Permission.KICK_MEMBERS or
            Permission.BAN_MEMBERS or Permission.MODERATE_MEMBERS

        fun canReport(server: Long): Boolean {
            val community = StoreStream.getGuilds().guilds[server]?.hasFeature(GuildFeature.COMMUNITY) == true
            val mine = StoreStream.getPermissions().guildPermissions[server] ?: 0L
            return community && (mine and MODERATION) != 0L
        }
    }
}
