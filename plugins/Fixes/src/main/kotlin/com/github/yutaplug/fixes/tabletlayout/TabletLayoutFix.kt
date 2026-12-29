package com.github.yutaplug.fixes.tabletlayout

import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.ViewCompat
import androidx.fragment.app.FragmentActivity
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.api.channel.ChannelUtils
import com.discord.databinding.WidgetHomeBinding
import com.discord.panels.OverlappingPanelsLayout
import com.discord.panels.PanelState
import com.discord.stores.StoreChannelsSelected
import com.discord.utilities.embed.EmbedResourceUtils
import com.discord.views.user.UserAvatarPresenceView
import com.discord.widgets.home.WidgetHome
import com.discord.widgets.home.WidgetHomeHeaderManager
import com.discord.widgets.home.WidgetHomeModel
import com.discord.widgets.tabs.NavigationTab
import com.discord.widgets.tabs.OnTabSelectedListener
import com.discord.widgets.tabs.TabsHostBottomNavigationView
import com.discord.widgets.tabs.TabsHostViewModel
import com.discord.widgets.tabs.WidgetTabsHost
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.OpenActivities
import com.github.yutaplug.fixes.modernlayout.ProfileBar
import de.robv.android.xposed.XC_MethodHook

/**
 * 126.21 has one layout for every screen: the chat slides away from over the lists. In a tablet's window the lists are
 * next to it instead ([DockedPanels]), the tabs are below the channel list ([UserArea]), and the other tabs open where
 * the chat is.
 *
 * Only finding out whether the window is a tablet's runs on phones: everything else is hooked with the first one.
 */
internal class TabletLayoutFix :
    Fix(
        "TabletLayout",
        "Tablet layout",
        "On tablets held sideways and in big, wide windows, the channel list stays open next to the chat, with your " +
            "profile, friends, mentions and settings below it. The members button shows or hides the member list on the " +
            "other side. On by default on tablets, but not on foldables.",
    ) {
    /** Only until someone picks. Worked out once, as the settings ask for it often. */
    override val enabledByDefault by lazy {
        try {
            TabletDevice.isTablet(Utils.appContext)
        } catch (e: Throwable) {
            logger.error("Couldn't tell whether this is a tablet", e)
            false
        }
    }

    private val barId by lazy { Utils.getResId("widget_tabs_host_bottom_navigation_view", "id") }
    private val homeId by lazy { Utils.getResId("widget_tabs_host_home", "id") }
    private val hostId by lazy { Utils.getResId("widget_tabs_host_nav_host", "id") }
    private val pagesId by lazy { Utils.getResId("widget_tabs_host_non_fullscreen_nav_host", "id") }

    private val type = OverlappingPanelsLayout::class.java
    private val listOpenAt by lazy { type.getDeclaredField("startPanelOpenedCenterPanelX").apply { isAccessible = true } }
    private val membersOpenAt by lazy { type.getDeclaredField("endPanelOpenedCenterPanelX").apply { isAccessible = true } }

    private val updateTabs by lazy {
        WidgetTabsHost::class.java.getDeclaredMethod("updateViews", TabsHostViewModel.ViewState::class.java)
            .apply { isAccessible = true }
    }

    private var hooked = false

    /** Only while Discord goes back from the chat, which ends with opening the channel list. */
    private var goingBackFrom: WidgetHome? = null

    override fun start(context: Context) {
        hooked = false
        patcher.patch(
            WidgetHome::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook { call ->
                try {
                    if (setUp(call.args[0] as View)) redrawTabs(call.thisObject as WidgetHome)
                } catch (e: Throwable) {
                    logger.error("Couldn't set up the tablet layout", e)
                }
            },
        )
        for (activity in OpenActivities.all()) {
            try {
                // Not decorView: at app start that would build the window before Discord sets it up.
                val root = activity.window?.peekDecorView() ?: continue
                if (setUp(root)) redraw(activity as? FragmentActivity ?: continue)
            } catch (e: Throwable) {
                logger.error("Couldn't turn the open screen into the tablet layout", e)
            }
        }
    }

    override fun stop(context: Context) {
        val screens = OpenActivities.all().filter { activity ->
            activity.window?.peekDecorView()?.let { DockedPanels.inside(it) } != null
        }
        DockedPanels.forget()
        // Made again the way Discord does it, like after turning the screen.
        for (screen in screens) screen.recreate()
    }

    private fun setUp(root: View): Boolean {
        val panels = DockedPanels.panelsIn(root) ?: return false
        if (!DockedPanels.isTablet(panels.resources)) {
            DockedPanels.forget()
            return false
        }
        if (!hooked) {
            hooked = true
            patchPanels()
            patchTabs()
            patchHeader()
            patchContent()
        }
        val picked = if (settings.exists(MEMBERS)) settings.getBool(MEMBERS, false) else null
        return DockedPanels.dock(panels, picked) != null
    }

    /** For a screen Discord has set up already: its tabs and the chat's header. */
    private fun redraw(activity: FragmentActivity) {
        for (host in activity.supportFragmentManager.fragments) {
            if (host !is WidgetTabsHost || host.view == null) continue
            val state = lastTabs.get(host) ?: continue
            updateTabs.invoke(host, state)
            val home = host.childFragmentManager.findFragmentById(homeId) as? WidgetHome ?: continue
            if (OpenTab.now == NavigationTab.HOME) home.onTabSelected()
        }
    }

    /**
     * When Android makes the screen again, like after resizing the window, Discord draws the tabs from what it still
     * knows before the home screen has its view. They were hidden then, until something about them changed.
     */
    private fun redrawTabs(home: WidgetHome) {
        val host = home.parentFragment as? WidgetTabsHost ?: return
        if (host.view == null) return
        updateTabs.invoke(host, lastTabs.get(host) ?: return)
    }

    private fun patchPanels() {
        // Every way of opening and closing a list ends here, but for swiping and for a locked channel list.
        patcher.patch(
            type.getDeclaredMethod(
                "updateCenterPanelXWithAnimation",
                java.lang.Float.TYPE,
                java.lang.Boolean.TYPE,
                java.lang.Long.TYPE,
            ),
            PreHook { call ->
                val panels = call.thisObject as OverlappingPanelsLayout
                val docked = DockedPanels.of(panels) ?: return@PreHook
                call.result = null
                when (call.args[0] as Float) {
                    listOpenAt.getFloat(panels) -> goingBackFrom?.activity?.moveTaskToBack(true)
                    membersOpenAt.getFloat(panels) -> docked.toggleMembers()?.let { settings.setBool(MEMBERS, it) }
                    // Discord closes the lists when a channel is opened, which can be from next to another tab here.
                    else -> OpenTab.open(NavigationTab.HOME)
                }
            },
        )
        // When Android makes the screen again, Discord opens the lists that were open before, like upright. Here that was
        // taken for a tap on the members button, and closing them right after for going back to the chat.
        for (name in arrayOf("handleStartPanelState", "handleEndPanelState")) {
            patcher.patch(
                type.getDeclaredMethod(name, PanelState::class.java),
                PreHook { call -> if (DockedPanels.of(call.thisObject as View) != null) call.result = null },
            )
        }
        patcher.patch(
            type.getDeclaredMethod("setStartPanelLockState", OverlappingPanelsLayout.LockState::class.java),
            PreHook { call -> if (DockedPanels.of(call.thisObject as View) != null) call.result = null },
        )
        patcher.patch(
            type.getDeclaredMethod("setEndPanelLockState", OverlappingPanelsLayout.LockState::class.java),
            PreHook { call ->
                val docked = DockedPanels.of(call.thisObject as View) ?: return@PreHook
                docked.lockMembers(call.args[0] == OverlappingPanelsLayout.LockState.CLOSE)
                call.result = null
            },
        )
        // Without a channel, Discord makes the channel list as wide as the window.
        patcher.patch(
            type.getDeclaredMethod("setStartPanelUseFullPortraitWidth", java.lang.Boolean.TYPE),
            PreHook { call -> if (DockedPanels.of(call.thisObject as View) != null) call.result = null },
        )
        // There's nothing to swipe.
        for (name in arrayOf("onInterceptTouchEvent", "onTouchEvent")) {
            patcher.patch(
                type.getDeclaredMethod(name, MotionEvent::class.java),
                PreHook { call -> if (DockedPanels.of(call.thisObject as View) != null) call.result = false },
            )
        }
        patcher.patch(
            WidgetHome::class.java.getDeclaredMethod("handleCenterPanelBack\$app_productionGoogleRelease"),
            object : XC_MethodHook() {
                override fun beforeHookedMethod(call: MethodHookParam) {
                    val home = call.thisObject as WidgetHome
                    if (DockedPanels.inside(home.view) != null) goingBackFrom = home
                }

                override fun afterHookedMethod(call: MethodHookParam) {
                    goingBackFrom = null
                }
            },
        )
    }

    private fun patchTabs() {
        // Discord hides the tabs while the channel list is closed.
        patcher.patch(
            updateTabs,
            PreHook { call ->
                val state = call.args[0] as TabsHostViewModel.ViewState
                if (state.showBottomNav || DockedPanels.inside((call.thisObject as WidgetTabsHost).view) == null) return@PreHook
                call.args[0] = state.copy(
                    state.selectedTab,
                    true,
                    state.bottomNavHeight,
                    state.myUserId,
                    state.visibleTabs,
                    state.numHomeNotifications,
                    state.numFriendsNotifications,
                )
            },
        )
        patcher.patch(
            updateTabs,
            Hook { call ->
                try {
                    val root = (call.thisObject as WidgetTabsHost).view ?: return@Hook
                    val docked = DockedPanels.inside(root) ?: return@Hook
                    placeTabs(root, docked, (call.args[0] as TabsHostViewModel.ViewState).selectedTab)
                } catch (e: Throwable) {
                    logger.error("Couldn't put the tabs below the channel list", e)
                }
            },
        )
        // Each tab's page does this once its view is made, and Discord then hides every page but the open one. When the
        // screen was made again on another tab, that hid the home screen, and the lists with it, after it was placed.
        patcher.patch(
            WidgetTabsHost::class.java.getDeclaredMethod(
                "registerTabSelectionListener",
                NavigationTab::class.java,
                OnTabSelectedListener::class.java,
            ),
            Hook { call ->
                val root = (call.thisObject as WidgetTabsHost).view ?: return@Hook
                if (DockedPanels.inside(root) != null) root.findViewById<View>(homeId)?.visibility = View.VISIBLE
            },
        )
        // Only the You tab and profiles have this picture. It gets each change of your name and status.
        patcher.patch(
            UserAvatarPresenceView::class.java.getDeclaredMethod("a", UserAvatarPresenceView.a::class.java),
            Hook { call ->
                UserArea.around(call.thisObject as View)?.show(call.args[0] as UserAvatarPresenceView.a)
            },
        )
    }

    private fun placeTabs(root: View, docked: DockedPanels, open: NavigationTab) {
        val bar = root.findViewById<TabsHostBottomNavigationView>(barId) ?: return
        val params = bar.layoutParams as ConstraintLayout.LayoutParams
        if (params.width != docked.barWidth) {
            params.width = docked.barWidth
            params.horizontalBias = 0f
            bar.layoutParams = params
        }
        bar.translationX = 0f
        val floating = ProfileBar.of(bar)
        if (floating != null) floating.fitUnder(docked.barWidth) else (UserArea.of(bar) ?: UserArea.make(bar))?.update(open)

        // The home screen stays, as the lists are in it, and the other pages go over its chat.
        val atHome = open == NavigationTab.HOME
        root.findViewById<View>(homeId)?.visibility = View.VISIBLE
        docked.showChat(atHome)
        root.findViewById<View>(pagesId)?.let { pages ->
            val place = pages.layoutParams as ViewGroup.MarginLayoutParams
            if (place.marginStart != docked.listEnd) {
                place.marginStart = docked.listEnd
                pages.layoutParams = place
            }
        }
        // Discord ends the pages above the tabs, which aren't below them here. They still end above the keyboard.
        val host = root.findViewById<View>(hostId) ?: return
        val end = host.layoutParams as ViewGroup.MarginLayoutParams
        val below = if (atHome) 0 else ViewCompat.getRootWindowInsets(root)?.systemWindowInsetBottom ?: 0
        if (end.bottomMargin != below) {
            end.bottomMargin = below
            host.layoutParams = end
        }
    }

    /** The button that opens the channel list has nothing to do. In a few places it's a way back instead, and stays. */
    private fun patchHeader() {
        patcher.patch(
            WidgetHomeHeaderManager::class.java.getDeclaredMethod(
                "configure",
                WidgetHome::class.java,
                WidgetHomeModel::class.java,
                WidgetHomeBinding::class.java,
            ),
            Hook { call ->
                val home = call.args[0] as WidgetHome
                if (DockedPanels.inside(home.view) == null) return@Hook
                home.unreadCountView.visibility = View.GONE
                if (!leadsBack(call.args[1] as WidgetHomeModel)) home.toolbar?.navigationIcon = null
            },
        )
    }

    private fun leadsBack(model: WidgetHomeModel): Boolean = when (val open = model.selectedChannel) {
        is StoreChannelsSelected.ResolvedSelectedChannel.ThreadDraft -> true
        is StoreChannelsSelected.ResolvedSelectedChannel.Channel -> open.peekParent != null || ChannelUtils.J(open.channel)
        else -> false
    }

    private fun patchContent() {
        // Discord makes pictures as wide as the window lets them be.
        patcher.patch(
            EmbedResourceUtils::class.java.getDeclaredMethod("computeMaximumImageWidthPx", Context::class.java),
            Hook { call ->
                val resources = (call.args[0] as Context).resources
                val lost = resources.displayMetrics.widthPixels - DockedPanels.chatWidth(resources)
                if (lost <= 0) return@Hook
                val around = resources.getDimensionPixelSize(Utils.getResId("uikit_guideline_chat", "dimen")) +
                    resources.getDimensionPixelSize(Utils.getResId("chat_cell_horizontal_spacing_padding", "dimen"))
                call.result = Math.min(call.result as Int, DockedPanels.chatWidth(resources) - around)
            },
        )
        PickerColumns.patch(patcher)
        // The untyped one, which Rx calls: Android can inline the typed one into it.
        for (reader in MemberPanel.READERS) {
            patcher.patch(
                Class.forName(reader).getDeclaredMethod("call", Any::class.java),
                PreHook { call -> if (MemberPanel.isShown) call.args[0] = PanelState.c.a },
            )
        }
    }

    private companion object {
        /** Whether the member list was open, where it fits. */
        const val MEMBERS = "tabletLayoutMembers"

        val lastTabs by lazy { WidgetTabsHost::class.java.getDeclaredField("viewState").apply { isAccessible = true } }
    }
}
