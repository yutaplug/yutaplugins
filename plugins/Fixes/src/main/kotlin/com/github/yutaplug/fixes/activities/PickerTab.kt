package com.github.yutaplug.fixes.activities

import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.view.View
import androidx.core.content.res.ResourcesCompat
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.stores.StoreStream
import com.discord.widgets.chat.input.WidgetChatInputAttachments
import com.github.yutaplug.fixes.ThemeUi
import com.google.android.material.tabs.TabLayout
import com.lytefast.flexinput.fragment.FlexInputFragment

/**
 * An Apps tab in the chat box's + menu (gallery, files, camera, and Aliucord's polls), like newer Discord's Apps button
 * there. The menu's tabs are its pages: one more page is added in chats (it's made with Discord's controller icon, then
 * its tab gets the Apps icon), and choosing its tab (tapped or swiped to) closes the menu and opens [AppLauncherSheet].
 */
internal object PickerTab {
    private const val TAB_TAG = "fixes.activities"

    /** The page's content description id, made up, which is how its tab is recognized when it's built. */
    private val descriptionId = View.generateViewId()

    fun install(fix: ActivitiesFix) {
        val pages = Class.forName("com.discord.widgets.chat.input.WidgetChatInputAttachments\$configureFlexInputContentPages\$1")
        val owner = pages.getDeclaredField("this\$0").apply { isAccessible = true }
        val pageClass = Class.forName(
            "com.discord.widgets.chat.input.WidgetChatInputAttachments\$configureFlexInputContentPages\$1\$page\$1",
        )
        val makePage = pageClass.getDeclaredConstructor(
            android.content.Context::class.java,
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
        )
        fix.patcher.patch(
            pages.getDeclaredMethod("invoke"),
            Hook { call ->
                try {
                    if (fix.isOptionOn(fix.pickerHidden)) return@Hook
                    val channelId = StoreStream.getChannelsSelected().id
                    if (channelId == 0L || ActivityLauncher.needsCall(channelId)) return@Hook
                    val icon = Utils.getResId("ic_controller_24dp", "drawable")
                    if (icon == 0) return@Hook
                    val input = WidgetChatInputAttachments.`access$getFlexInputFragment$p`(
                        owner.get(call.thisObject) as WidgetChatInputAttachments,
                    )
                    val current = input.r ?: return@Hook
                    val added = makePage.newInstance(input.requireContext(), icon, descriptionId)
                    val all = arrayOfNulls<Any>(current.size + 1)
                    System.arraycopy(current, 0, all, 0, current.size)
                    all[current.size] = added
                    @Suppress("UNCHECKED_CAST")
                    input.r = java.util.Arrays.copyOf(all, all.size, current.javaClass) as Array<b.b.a.d.d.a>
                } catch (e: Throwable) {
                    fix.logger.error("Couldn't add Apps to the + menu", e)
                }
            },
        )

        // Each page's tab gets its content description from the page's id: the made-up one names and marks ours.
        fix.patcher.patch(
            TabLayout.Tab::class.java.getDeclaredMethod("setContentDescription", Int::class.javaPrimitiveType),
            PreHook { call ->
                if (call.args[0] as Int != descriptionId) return@PreHook
                val tab = call.thisObject as TabLayout.Tab
                tab.tag = TAB_TAG
                call.result = tab.setContentDescription("Apps" as CharSequence)
            },
        )

        // Discord's tint doesn't reach an added tab's icon, which stayed plain white: it gets the chat box's icon
        // color instead, as Aliucord's polls tab does.
        fix.patcher.patch(
            TabLayout.Tab::class.java.getDeclaredMethod("setIcon", Int::class.javaPrimitiveType),
            Hook { call ->
                val icon = Utils.getResId("ic_controller_24dp", "drawable")
                if (icon == 0 || call.args[0] as Int != icon) return@Hook
                val tab = call.thisObject as TabLayout.Tab
                // Newer Discord's Apps icon, from Fixes' own resources (the page had to be made with one of Discord's).
                fix.plugin.resources?.let { own ->
                    val apps = own.getIdentifier("ic_app_launcher_24dp", "drawable", "com.github.yutaplug.fixes")
                    if (apps != 0) ResourcesCompat.getDrawable(own, apps, null)?.let { tab.setIcon(it) }
                }
                val color = ThemeUi.color(tab.view.context, "flexInputIconColor", 0xFFB9BBBE.toInt())
                tab.icon?.colorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_ATOP)
            },
        )

        // A swipe to the page selects its tab too, so this covers both.
        fix.patcher.patch(
            b.b.a.a.b::class.java.getDeclaredMethod("onTabSelected", TabLayout.Tab::class.java),
            PreHook { call ->
                val tab = call.args[0] as TabLayout.Tab
                if (tab.tag != TAB_TAG) return@PreHook
                call.result = null
                try {
                    val menu = (call.thisObject as b.b.a.a.b).a
                    val channelId = StoreStream.getChannelsSelected().id
                    val screen = menu.activity
                    // Closes the + menu, the way Discord's own Create Thread tab does.
                    (menu.parentFragment as? FlexInputFragment)?.s?.onContentDialogDismissed(false)
                    if (screen != null && channelId != 0L) fix.openSheetFrom(screen, channelId)
                } catch (e: Throwable) {
                    fix.logger.error("Couldn't open the app launcher from the + menu", e)
                }
            },
        )

        // The menu can come back on its last page after the sheet it opened is closed; that's not a new pick (it
        // comes back with its first tab marked), so it's only closed again instead of reopening the sheet.
        fix.patcher.patch(
            b.b.a.a.c::class.java.getDeclaredMethod("onPageSelected", Int::class.javaPrimitiveType),
            PreHook { call ->
                val menu = (call.thisObject as b.b.a.a.c).a
                val tabs = menu.l ?: return@PreHook
                val tab = tabs.getTabAt(call.args[0] as Int) ?: return@PreHook
                if (tab.tag == TAB_TAG && tabs.selectedTabPosition == 0 && call.args[0] as Int != 0) {
                    (menu.parentFragment as? FlexInputFragment)?.s?.onContentDialogDismissed(false)
                    call.result = null
                }
            },
        )
    }
}
