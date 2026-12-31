package com.github.yutaplug.fixes.showperms

import android.content.Context
import android.view.View
import androidx.fragment.app.Fragment
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.widgets.channels.list.WidgetChannelsListAdapter
import com.discord.widgets.channels.list.WidgetChannelsListItemChannelActions
import com.discord.widgets.channels.list.items.ChannelListItem
import com.discord.widgets.channels.list.items.ChannelListItemVoiceChannel
import com.discord.widgets.user.usersheet.WidgetUserSheet
import com.discord.widgets.user.usersheet.WidgetUserSheetViewModel
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.github.yutaplug.fixes.channelmenu.ChannelRows
import de.robv.android.xposed.XC_MethodHook

/**
 * What people may do: a section on profiles with someone's permissions in the server ([PermissionSection]), and a row in
 * the menu of channels and categories that opens who may do what there ([ChannelPermissionsPage]). All of it is worked
 * out from what Discord already has loaded.
 */
internal class ShowPermissionsFix :
    Fix(
        "ShowPerms",
        "Show permissions",
        "Shows someone's permissions in a server on their profile, and adds View Permissions to the menu that opens when you " +
            "hold a channel or category: what you, roles and members can do there. The newer permissions are included.",
    ) {
    private val onProfiles = FixOption(
        "showPermsOnProfiles",
        "On profiles",
        "Adds a Permissions section to profiles you open in a server.",
        true,
    )

    private val inMenus = FixOption(
        ChannelRows.PERMISSIONS_OPTION,
        "In channel menus",
        "Adds View Permissions to the menu that opens when you hold a channel or category. Holding a voice channel opens " +
            "that menu too.",
        true,
    )

    override val fixOptions get() = listOf(onProfiles, inMenus)

    private val rowId = View.generateViewId()

    override fun start(context: Context) {
        if (isOptionOn(onProfiles)) addSections()
        if (isOptionOn(inMenus)) addRows()
    }

    override fun stop(context: Context) = PermissionSection.removeAll()

    private fun addSections() {
        patcher.patch(
            WidgetUserSheet::class.java.getDeclaredMethod("configureUI", WidgetUserSheetViewModel.ViewState::class.java),
            Hook { call ->
                val state = call.args[0] as? WidgetUserSheetViewModel.ViewState.Loaded ?: return@Hook
                val sheet = (call.thisObject as Fragment).view ?: return@Hook
                try {
                    PermissionSection.show(sheet, state)
                } catch (e: Throwable) {
                    logger.error("Couldn't show someone's permissions", e)
                }
            },
        )
    }

    private fun addRows() {
        patcher.patch(
            ChannelRows.setUp,
            Hook { call ->
                val channel = (call.args[0] as? WidgetChannelsListItemChannelActions.Model ?: return@Hook).channel
                val sheet = call.thisObject as WidgetChannelsListItemChannelActions
                // DMs open the same menu.
                if (channel.i() == 0L) {
                    sheet.view?.findViewById<View>(rowId)?.visibility = View.GONE
                    return@Hook
                }
                val row = ChannelListParts.sheetRow(sheet, rowId, Utils.getResId(ChannelRows.EDIT, "id")) ?: return@Hook
                row.visibility = View.VISIBLE
                ChannelListParts.label(row, ChannelRows.PERMISSIONS_LABEL, "ic_shieldstar_24dp")
                row.setOnClickListener { view ->
                    val page = ChannelPermissionsPage(channel.i(), channel.k())
                    // The menu closes once another screen is in front.
                    Utils.openPageWithProxy(view.context, page)
                    sheet.dismiss()
                }
            },
        )
        // In 126.21, holding a voice channel opens its settings, or does nothing for people who can't change them. At the
        // highest priority, so last: Clone channel sets a listener that only opens the menu for some.
        patcher.patch(
            WidgetChannelsListAdapter.ItemChannelVoice::class.java
                .getDeclaredMethod("onConfigure", Integer.TYPE, ChannelListItem::class.java),
            object : XC_MethodHook(PRIORITY_HIGHEST) {
                override fun afterHookedMethod(call: MethodHookParam) {
                    val channelId = (call.args[1] as? ChannelListItemVoiceChannel ?: return).channel.k()
                    (call.thisObject as WidgetChannelsListAdapter.ItemChannelVoice).itemView.setOnLongClickListener { view ->
                        val screen = ChannelListParts.activityOf(view.context) ?: return@setOnLongClickListener false
                        WidgetChannelsListItemChannelActions.show(screen.supportFragmentManager, channelId)
                        true
                    }
                }
            },
        )
    }
}
