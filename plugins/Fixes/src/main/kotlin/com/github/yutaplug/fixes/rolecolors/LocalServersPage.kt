package com.github.yutaplug.fixes.rolecolors

import android.graphics.Color
import android.view.View
import android.widget.TextView
import com.aliucord.Utils
import com.aliucord.fragments.SettingsPage
import com.discord.stores.StoreStream
import com.discord.views.CheckedSetting
import com.github.yutaplug.fixes.ThemeUi
import com.lytefast.flexinput.R

/**
 * The servers the local style of Enhanced role colors is drawn in: a native switch for each server you're in. While a
 * style is picked, the last server can't be switched off (the style needs one). Opened with a [pending] style when a
 * style was picked before any server: it's turned on once the page closes with a server picked.
 *
 * Run by Aliucord's proxy like every settings page, so it never checks `isAdded` or `view`.
 */
internal class LocalServersPage(
    private val fix: EnhancedRoleColorsFix,
    private val pending: RoleColors.Style? = null,
) : SettingsPage() {
    override fun onViewBound(view: View) {
        super.onViewBound(view)
        setActionBarTitle("Local style servers")
        setActionBarSubtitle(fix.title)
        val context = linearLayout.context
        linearLayout.setBackgroundColor(ThemeUi.color(context, "colorBackgroundPrimary", Color.DKGRAY))
        linearLayout.setPadding(0, 0, 0, ThemeUi.dp(context, 16))

        addView(
            TextView(context, null, 0, R.i.UiKit_Settings_Item_SubText).apply {
                text = "Colored roles in the servers you pick here are shown in the local style, on this phone only. " +
                    "Pick at least one."
            },
        )

        val guilds = StoreStream.getGuilds().guilds.values.sortedBy { it.name.lowercase() }
        for (guild in guilds) {
            val row = Utils.createCheckedSetting(context, CheckedSetting.ViewType.SWITCH, guild.name, null)
            row.isChecked = guild.id in fix.localServers()
            row.setOnCheckedListener { on ->
                val servers = LinkedHashSet(fix.localServers())
                if (on) {
                    servers.add(guild.id)
                } else {
                    servers.remove(guild.id)
                    if (servers.isEmpty() && fix.localStyle() != RoleColors.Style.SOLID) {
                        // The style needs a server: turn it off first.
                        Utils.showToast("Pick another server first, or set Local style to Off")
                        row.isChecked = true
                        return@setOnCheckedListener
                    }
                }
                fix.saveLocalServers(servers)
            }
            addView(row)
        }
    }

    override fun onDestroyView() {
        if (pending != null && fix.localServers().isNotEmpty()) fix.saveLocalStyle(pending)
        fix.refreshOptionsPage()
        super.onDestroyView()
    }
}
