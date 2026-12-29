package com.github.yutaplug.fixes.modernlayout

import android.content.Context
import android.view.View
import androidx.core.view.WindowInsetsCompat
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.stores.StoreStream
import com.discord.views.user.UserAvatarPresenceView
import com.discord.widgets.tabs.TabsHostBottomNavigationView
import com.discord.widgets.tabs.TabsHostViewModel
import com.discord.widgets.tabs.WidgetTabsHost
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.channellist.FavoriteChannelsFix
import com.github.yutaplug.fixes.statusline.StatusLineFix
import com.github.yutaplug.fixes.tabletlayout.UserArea
import java.lang.ref.WeakReference

/**
 * Newer Discord's floating bar with your profile ([ProfileBar]). Made on Discord's own update of the tabs, which also
 * runs each time the home screen is back in front, so it needs no restart.
 */
internal class ProfileBarFix :
    Fix(
        "ModernProfileBar",
        "Floating profile bar",
        "A floating card with your picture, name and status takes the place of the tabs at the bottom, with Friends, " +
            "Search and your mentions next to it. Tap your name for your settings, or hold it to change your " +
            "status. Tap it again to go back, or swipe the bar to switch between your server and direct messages. Pick the " +
            "icons and its shape in its options.",
    ) {
    private val bars = ArrayList<WeakReference<ProfileBar>>()

    private val tapAgain = FixOption(
        "profileBarTapAgain",
        "Tap again to go back",
        "In your settings, tapping your name again goes back to your servers and messages. The Friends and Mentions icons " +
            "do the same. When off, a Home button shows on those screens instead.",
        true,
    )
    private val swipe = FixOption(
        "profileBarSwipe",
        "Swipe to switch",
        "Swiping the bar to either side switches between your direct messages and the server you were last in.",
        true,
    )
    private val small = FixOption(
        "profileBarSmallPicture",
        "Smaller picture",
        "Your picture fits inside the bar instead of sticking out of it.",
        false,
    )
    private val pill = FixOption("profileBarPill", "Pill shape", "The bar's ends are fully round.", false)
    private val nameplate = FixOption(
        "profileBarNameplate",
        "Nameplate",
        "Your nameplate, if you have one, is the bar's background. It, your avatar decoration and your server tag only show " +
            "while they're on in Aliucord's Decorations plugin, as they are by default.",
        true,
    )
    private val slide = FixOption(
        "profileBarSlide",
        "Slide your settings",
        "Your settings slide up when you open them, and down when you go back. When off, they open right away.",
        true,
    )
    private val friends = FixOption(
        "profileBarFriends",
        "Friends icon",
        "Opens your friends list, which has no other button while the bar takes the place of the tabs.",
        true,
    )
    private val search = FixOption(
        "profileBarSearch",
        "Search icon",
        "Opens search. The box above your direct messages opens it too.",
        true,
    )
    private val mentions = FixOption(
        "profileBarMentions",
        "Mentions icon",
        "Opens your recent mentions. It's a bell with Newer icons on, and Discord's old @ icon without.",
        true,
    )

    override val fixOptions = listOf(tapAgain, swipe, slide, small, pill, nameplate, friends, search, mentions)

    override fun start(context: Context) {
        val shown = ProfileBar.Shown(
            isOptionOn(tapAgain),
            isOptionOn(friends),
            isOptionOn(search),
            isOptionOn(mentions),
            isOptionOn(swipe),
            isOptionOn(slide),
        )
        val allowed = BarLooks.Allowed.read(isOptionOn(nameplate))
        val line = plugin.fixes.first { it is StatusLineFix } as StatusLineFix
        patcher.patch(
            TabsHostBottomNavigationView::class.java.declaredMethods.first { it.name == "updateView" },
            Hook { call ->
                try {
                    val tabs = call.thisObject as TabsHostBottomNavigationView
                    var bar = ProfileBar.of(tabs)
                    if (bar == null) {
                        // The tablet layout's own, from before this was turned on.
                        UserArea.of(tabs)?.undo()
                        // Newer icons and New themes may start after this fix, so they're only asked about here.
                        val look = ProfileBar.Look(
                            isOptionOn(small),
                            isOptionOn(pill),
                            allowed,
                            plugin.hasNewIcons(),
                            plugin.newThemes.colorsTabs(),
                        )
                        bar = ProfileBar.make(tabs, look, line, ::switchSides)
                        if (bar != null) {
                            bars.removeAll { it.get() == null }
                            bars.add(WeakReference(bar))
                        }
                    }
                    bar?.update(call.args[0], shown)
                } catch (e: Throwable) {
                    logger.error("Couldn't make the profile bar", e)
                }
            },
        )
        // Around the update above: right after it, Discord sets where the open tab's page ends.
        val tabsId = Utils.getResId("widget_tabs_host_bottom_navigation_view", "id")
        patcher.patch(
            WidgetTabsHost::class.java.getDeclaredMethod("updateViews", TabsHostViewModel.ViewState::class.java),
            Hook { call ->
                try {
                    val tabs = (call.thisObject as WidgetTabsHost).view?.findViewById<View>(tabsId) ?: return@Hook
                    val state = call.args[0] as TabsHostViewModel.ViewState
                    ProfileBar.of(tabs)?.reach(state.selectedTab, state.bottomNavHeight)
                } catch (e: Throwable) {
                    logger.error("Couldn't let the page go on behind the profile bar", e)
                }
            },
        )
        // Discord's listener on the tabs, which runs when the keyboard or the system's bars come and go.
        patcher.patch(
            Class.forName("com.discord.widgets.tabs.WidgetTabsHost\$setPanelWindowInsetsListeners\$4")
                .getDeclaredMethod("onApplyWindowInsets", View::class.java, WindowInsetsCompat::class.java),
            Hook { call ->
                try {
                    ProfileBar.of(call.args[0] as View)?.stayDown((call.args[1] as WindowInsetsCompat).systemWindowInsetBottom)
                } catch (e: Throwable) {
                    logger.error("Couldn't keep the profile bar behind the keyboard", e)
                }
            },
        )
        // Only the You tab and profiles have this picture. It gets each change of your name and status.
        patcher.patch(
            UserAvatarPresenceView::class.java.getDeclaredMethod("a", UserAvatarPresenceView.a::class.java),
            Hook { call ->
                try {
                    ProfileBar.around(call.thisObject as UserAvatarPresenceView)
                        ?.show(call.args[0] as UserAvatarPresenceView.a)
                } catch (e: Throwable) {
                    logger.error("Couldn't show your name and status", e)
                }
            },
        )
    }

    /** Between the direct messages and the server that was open last, like tapping them in the server list. */
    private fun switchSides() {
        val store = StoreStream.getGuildSelected()
        val target = if (store.selectedGuildId != 0L) {
            0L
        } else {
            // The latest one first. None after joining no server, or only opening direct messages since signing in.
            store.recentlySelectedGuildIds.firstOrNull { it != 0L } ?: return
        }
        // Favorites covers whichever is selected.
        for (fix in plugin.fixes) if (fix is FavoriteChannelsFix) fix.leaveServer()
        store.set(target)
    }

    override fun stop(context: Context) {
        for (bar in bars) bar.get()?.undo()
        bars.clear()
    }
}
