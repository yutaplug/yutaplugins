package com.github.yutaplug.fixes.newserversettings

import android.content.Context
import android.view.View
import android.view.ViewGroup
import com.aliucord.Utils
import com.discord.widgets.servers.WidgetServerSettings
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.layout.DiscordCardsFix
import com.github.yutaplug.fixes.newserversettings.automod.AutoModPage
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
        "Sorts server settings into the groups newer Discord has, and adds AutoMod: rules that block messages, send " +
            "alerts or time members out by themselves. More backported settings pages are coming soon.",
    ) {
    /** The arranged lists, to put them back when this is turned off. Each list's [GroupedList] is only held by its views. */
    private val lists = WeakHashMap<View, Boolean>()

    override fun start(context: Context) {
        // What runs each time the server or your permissions change. It calls the screen's configureUI, which is private,
        // so Android may build that into its caller, where a hook on it wouldn't run.
        val update = Class.forName("com.discord.widgets.servers.WidgetServerSettings\$onViewBoundOrOnResume\$1")
        var holder: Class<*>? = update
        while (holder != null && holder.declaredFields.none { it.name == "receiver" }) holder = holder.superclass
        val screenOf = holder!!.getDeclaredField("receiver").apply { isAccessible = true }
        patcher.patch(
            update.getDeclaredMethod("invoke", Any::class.java),
            object : XC_MethodHook() {
                override fun afterHookedMethod(call: MethodHookParam) {
                    val model = call.args[0] as? WidgetServerSettings.Model ?: return
                    val screen = screenOf.get(call.thisObject) as? WidgetServerSettings ?: return
                    try {
                        show(screen, model)
                    } catch (e: Throwable) {
                        logger.error("Couldn't arrange the server settings", e)
                    }
                }
            },
        )
    }

    override fun stop(context: Context) {
        for (list in ArrayList(lists.keys)) (list?.tag as? GroupedList)?.undo()
        lists.clear()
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
            list.tag = made
            lists[list] = true
        }
        grouped.show(GroupedList.AUTOMOD, rights.canManageServer)
        grouped.showGroups(rights.canManageServer)
        cards.arrangeList(list)
    }
}
