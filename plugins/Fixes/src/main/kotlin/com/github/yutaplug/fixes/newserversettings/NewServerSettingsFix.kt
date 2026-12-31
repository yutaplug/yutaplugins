package com.github.yutaplug.fixes.newserversettings

import android.content.Context
import android.view.View
import android.view.ViewGroup
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.widgets.channels.permissions.WidgetChannelSettingsEditPermissions
import com.discord.widgets.channels.permissions.WidgetChannelSettingsEditPermissionsModel
import com.discord.widgets.servers.WidgetServerSettings
import com.discord.widgets.servers.WidgetServerSettingsEditRole
import com.discord.widgets.servers.WidgetServerSettingsRoles
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.layout.DiscordCardsFix
import com.github.yutaplug.fixes.newserversettings.automod.AutoModPage
import com.github.yutaplug.fixes.newserversettings.roles.RoleCounts
import com.github.yutaplug.fixes.newserversettings.roles.RoleList
import com.github.yutaplug.fixes.newserversettings.roles.RolePage
import com.github.yutaplug.fixes.newserversettings.sounds.SoundsPage
import com.github.yutaplug.fixes.newserversettings.stickers.StickersPage
import de.robv.android.xposed.XC_MethodHook
import java.util.WeakHashMap

/**
 * Newer Discord's server settings: the list in its groups ([GroupedList]), with the pages this version doesn't have.
 * Each page's row is only there for those who can use it.
 */
internal class NewServerSettingsFix(private val cards: DiscordCardsFix) :
    Fix(
        "NewServerSettings",
        "Newer server settings",
        "Sorts server settings into the groups newer Discord has, and adds pages. AutoMod: rules that block messages, " +
            "send alerts or time members out by themselves. Stickers and Soundboard: add, change and delete the server's " +
            "stickers and sounds. The Create Expressions permission works too: with it you can add emojis, stickers and " +
            "sounds and change your own. Roles " +
            "look like in newer Discord, with how many members each has, their icon, and pages for their permissions and " +
            "members. Roles and channels have switches for the newer permissions. More backported settings pages are coming soon.",
    ) {
    override val alsoReplaces get() = listOf("ManageStickers")

    /** The arranged lists, to put them back when this is turned off. Each list's [GroupedList] is only held by its views. */
    private val lists = WeakHashMap<View, Boolean>()

    /** The role pages with [RolePage] and [NewPermissions] on them, and the role lists with [RoleList]. */
    private val rolePages = WeakHashMap<View, Boolean>()
    private val roleLists = WeakHashMap<View, Boolean>()
    private var channelPages: NewChannelPermissions? = null

    override fun start(context: Context) {
        afterUpdates(WidgetServerSettings::class.java) { screen, model ->
            if (model is WidgetServerSettings.Model) show(screen as WidgetServerSettings, model)
        }
        afterUpdates(WidgetServerSettingsEditRole::class.java) { screen, model ->
            // Without a role Discord is closing the page.
            val page = (screen as WidgetServerSettingsEditRole).view
            if (page != null && model is WidgetServerSettingsEditRole.Model && model.role != null) {
                rolePages[page] = true
                NewPermissions.of(page)?.update(screen, model)
                RolePage.of(screen, logger)?.update(model)
            }
        }
        // Before Discord fills the page in and colors the top of the screen.
        patcher.patch(
            WidgetServerSettingsEditRole::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook { call ->
                try {
                    val page = call.args[0] as View
                    rolePages[page] = true
                    RolePage.make(call.thisObject as WidgetServerSettingsEditRole, page, logger)
                } catch (e: Throwable) {
                    logger.error("Couldn't change a role's page", e)
                }
            },
        )
        afterUpdates(WidgetServerSettingsRoles::class.java) { screen, model ->
            val page = (screen as WidgetServerSettingsRoles).view
            if (page != null && model is WidgetServerSettingsRoles.Model) {
                roleLists[page] = true
                RoleList.of(screen, resources, logger)?.update(model)
            }
        }
        val channels = NewChannelPermissions(patcher, logger)
        channels.start()
        channelPages = channels
        afterUpdates(WidgetChannelSettingsEditPermissions::class.java) { screen, model ->
            if (model is WidgetChannelSettingsEditPermissionsModel) {
                channels.update(screen as WidgetChannelSettingsEditPermissions, model)
            }
        }
        OwnEmojis(patcher, logger).start()
    }

    /**
     * Runs [then] each time what a [screen] shows changes, like the server or your permissions. Discord's own function
     * for that calls the screen's configureUI, which is private, so Android may build that into its caller, where a hook
     * on it wouldn't run.
     */
    private fun afterUpdates(screen: Class<*>, then: (Any, Any?) -> Unit) {
        val update = Class.forName(screen.name + "\$onViewBoundOrOnResume\$1")
        var holder: Class<*>? = update
        while (holder != null && holder.declaredFields.none { it.name == "receiver" }) holder = holder.superclass
        val screenOf = holder!!.getDeclaredField("receiver").apply { isAccessible = true }
        patcher.patch(
            update.getDeclaredMethod("invoke", Any::class.java),
            object : XC_MethodHook() {
                override fun afterHookedMethod(call: MethodHookParam) {
                    try {
                        then(screenOf.get(call.thisObject) ?: return, call.args[0])
                    } catch (e: Throwable) {
                        logger.error("Couldn't change ${screen.simpleName}", e)
                    }
                }
            },
        )
    }

    override fun stop(context: Context) {
        for (list in ArrayList(lists.keys)) (list?.tag as? GroupedList)?.undo()
        lists.clear()
        for (page in ArrayList(rolePages.keys)) {
            if (page == null) continue
            RolePage.remove(page)
            NewPermissions.remove(page)
        }
        rolePages.clear()
        for (page in ArrayList(roleLists.keys)) if (page != null) RoleList.remove(page)
        roleLists.clear()
        RoleCounts.clear()
        channelPages?.stop()
        channelPages = null
    }

    private fun show(screen: WidgetServerSettings, model: WidgetServerSettings.Model) {
        val rights = model.manageGuildContext
        // Discord is closing the screen.
        if (!rights.canManage()) return
        val general = screen.view?.findViewById<View>(ThemeUi.resourceId("server_settings_section_general_settings", "id"))
        val list = general?.parent as? ViewGroup ?: return
        val guildId = model.guild.id
        val grouped = list.tag as? GroupedList ?: GroupedList(list).also { made ->
            made.arrange()
            made.addRow(GroupedList.AUTOMOD, "AutoMod", resources, "ic_search_bot") { row ->
                Utils.openPageWithProxy(row.context, AutoModPage(guildId, resources))
            }
            val sounds = StickersPage.words(list.context, "guild_settings_soundboard", "Soundboard")
            made.addRow(GroupedList.SOUNDS, sounds, resources, "ic_soundboard_24dp") { row ->
                Utils.openPageWithProxy(row.context, SoundsPage(guildId, resources))
            }
            val stickers = StickersPage.words(list.context, "guild_settings_stickers", "Stickers")
            made.addRow(GroupedList.STICKERS, stickers, resources, "new_icon_sticker") { row ->
                Utils.openPageWithProxy(row.context, StickersPage(guildId, resources))
            }
            list.tag = made
            lists[list] = true
        }
        grouped.show(GroupedList.AUTOMOD, rights.canManageServer)
        // The emojis' permissions are the stickers' and sounds' too.
        val expressions = ExpressionRights.of(guildId).let { it.canCreate || it.canManage }
        grouped.show(GroupedList.STICKERS, expressions)
        grouped.show(GroupedList.SOUNDS, expressions)
        grouped.showGroups(rights.canManageServer)
        cards.arrangeList(list)
    }
}
