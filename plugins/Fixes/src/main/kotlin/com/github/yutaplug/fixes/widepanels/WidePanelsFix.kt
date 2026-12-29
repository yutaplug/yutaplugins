package com.github.yutaplug.fixes.widepanels

import android.animation.ValueAnimator
import android.content.Context
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.panels.OverlappingPanelsLayout
import com.discord.panels.PanelState
import com.discord.widgets.chat.list.InlineMediaView
import com.discord.widgets.home.WidgetHome
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.OpenActivities
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.tabletlayout.DockedPanels
import java.util.WeakHashMap
import kotlin.coroutines.Continuation

/**
 * While a side panel is open, Discord makes the chat half see-through and darkens its media with their `opacity_shim`.
 * That's meant for the narrow strip of chat a phone shows then. Side panels are at most 360dp wide, so on tablets and
 * unfolded phones most of the chat stays in view, all of it grey. Here it keeps its normal look on those, and the tabs
 * come in with the channel list ([SlidingTabs]).
 *
 * The panels call their listeners right after they fade the chat, so nothing on their way (each frame of a swipe) is
 * hooked.
 */
internal class WidePanelsFix :
    Fix(
        "WidePanels",
        "Side panels on wide screens",
        "On tablets, unfolded phones and in landscape, the chat no longer turns grey and its images dark while the " +
            "channel list or member list is open next to it, and the bar with the tabs comes in from the side with the " +
            "channel list instead of moving up over the chat box.",
    ) {
    private val panelsId by lazy { Utils.getResId("overlapping_panels", "id") }
    private val chatId by lazy { Utils.getResId("panel_center", "id") }
    private val shimId by lazy { Utils.getResId("opacity_shim", "id") }

    private val type = OverlappingPanelsLayout::class.java
    private val sideWidth by lazy { type.getDeclaredField("nonFullScreenSidePanelWidth").apply { isAccessible = true } }
    private val listenerLists by lazy {
        listOf("startPanelStateListeners", "endPanelStateListeners").map { name ->
            type.getDeclaredField(name).apply { isAccessible = true }
        }
    }

    /** The home screens' panels that have an [Unfade] and a [MoveTabs]. */
    private val watched = WeakHashMap<OverlappingPanelsLayout, Boolean>()

    /** Kept only by the panels it's for. */
    private inner class Unfade(private val panels: OverlappingPanelsLayout) : OverlappingPanelsLayout.PanelStateListener {
        override fun onPanelStateChange(state: PanelState) {
            // Only a fully open panel fades the chat.
            if (state is PanelState.c && isWide(panels)) panels.findViewById<View>(chatId)?.alpha = 1f
        }
    }

    /** Runs on each frame the panels move, so it keeps the views it needs. Kept only by the panels it's for, too. */
    private inner class MoveTabs(private val panels: OverlappingPanelsLayout) : OverlappingPanelsLayout.PanelStateListener {
        private var knownBar: View? = null
        private var knownHome: View? = null

        override fun onPanelStateChange(state: PanelState) {
            if (!isWide(panels)) return
            val root = if (knownBar == null || knownHome == null) panels.rootView else panels
            val bar = knownBar ?: SlidingTabs.barIn(root)?.also { knownBar = it } ?: return
            val home = knownHome ?: SlidingTabs.homeIn(root)?.also { knownHome = it } ?: return
            // The other tabs always have the bar.
            if (home.visibility == View.VISIBLE) SlidingTabs.follow(panels, bar)
        }
    }

    override fun start(context: Context) {
        patcher.patch(
            WidgetHome::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook { call -> watch(call.args[0] as View) },
        )
        patchMedia()
        patchTabs()
        for (activity in OpenActivities.all()) {
            // Not decorView: at app start that would build the window before Discord sets it up, which hides the status bar.
            val panels = watch(activity.window?.peekDecorView() ?: continue) ?: continue
            if (isOpen(panels) && isWide(panels)) setFaded(panels, false)
        }
    }

    override fun stop(context: Context) {
        for (panels in ArrayList(watched.keys)) {
            if (panels == null) continue
            for (list in listenerLists) {
                val listeners = (list.get(panels) as ArrayList<*>).iterator()
                while (listeners.hasNext()) listeners.next().let { if (it is Unfade || it is MoveTabs) listeners.remove() }
            }
            if (isOpen(panels)) setFaded(panels, true)
            SlidingTabs.barIn(panels.rootView)?.translationX = 0f
        }
        watched.clear()
    }

    private fun watch(root: View): OverlappingPanelsLayout? {
        val panels = root.findViewById<View>(panelsId) as? OverlappingPanelsLayout ?: return null
        if (watched.put(panels, true) == null) {
            val unfade = Unfade(panels)
            panels.registerStartPanelStateListeners(unfade)
            panels.registerEndPanelStateListeners(unfade)
            panels.registerStartPanelStateListeners(MoveTabs(panels))
        }
        return panels
    }

    /** Runs once for each image or video that comes into view, and when a panel opens or closes. */
    private fun patchMedia() {
        val collector = Class.forName(
            "com.discord.widgets.chat.list.InlineMediaView\$onViewAttachedToWindow\$1\$invokeSuspend\$\$inlined\$collect\$1",
        )
        val outer = collector.getDeclaredField("this$0").apply { isAccessible = true }
        val media = outer.type.getDeclaredField("this$0").apply { isAccessible = true }
        patcher.patch(
            collector,
            "emit",
            arrayOf(Any::class.java, Continuation::class.java),
            Hook { call ->
                if (call.args[0] != true) return@Hook
                val view = media.get(outer.get(call.thisObject)) as? InlineMediaView ?: return@Hook
                val panels = panelsAround(view) ?: return@Hook
                if (isWide(panels)) view.findViewById<View>(shimId)?.visibility = View.GONE
            },
        )
    }

    /** Discord's own animations of the bar, up and down. They only run for a moment, when it comes or goes. */
    private fun patchTabs() {
        for (up in booleanArrayOf(true, false)) {
            val number = if (up) 1 else 2
            val animation = Class.forName("com.discord.widgets.tabs.WidgetTabsHost\$updateViews\$\$inlined\$apply\$lambda\$$number")
            val host = animation.getDeclaredField("this$0").apply { isAccessible = true }
            patcher.patch(
                animation.getDeclaredMethod("onAnimationUpdate", ValueAnimator::class.java),
                PreHook { call ->
                    val root = (host.get(call.thisObject) as Fragment).view ?: return@PreHook
                    if (replaceMove(root, up)) call.result = null
                },
            )
        }
    }

    /** Whether the bar is moved by the channel list instead of by Discord's animation, [up] or down. */
    private fun replaceMove(root: View, up: Boolean): Boolean {
        val bar = SlidingTabs.barIn(root) ?: return false
        val panels = root.findViewById<View>(panelsId) as? OverlappingPanelsLayout
        // In the tablet layout the bar never moves.
        if (panels != null && DockedPanels.of(panels) != null) return false
        if (panels == null || SlidingTabs.homeIn(root)?.visibility != View.VISIBLE || !isWide(panels)) {
            if (bar.translationX != 0f) bar.translationX = 0f
            return false
        }
        // Coming from another tab with the channel list closed, the bar is still there: Discord takes it away.
        if (!up && SlidingTabs.progress(panels) == 0f && bar.translationY < bar.height) return false
        SlidingTabs.follow(panels, bar)
        return true
    }

    private fun panelsAround(view: View): OverlappingPanelsLayout? {
        var parent = view.parent
        while (parent != null) {
            if (parent is OverlappingPanelsLayout) return parent
            parent = parent.parent
        }
        return null
    }

    private fun isOpen(panels: OverlappingPanelsLayout) = panels.selectedPanel != OverlappingPanelsLayout.Panel.CENTER

    /**
     * Whether much of the chat stays in view next to an open panel. Not from where the chat is now: media can come
     * into view before the panels are laid out, when the screen is made again for unfolding the phone.
     */
    private fun isWide(panels: OverlappingPanelsLayout): Boolean {
        val window = panels.resources.displayMetrics.widthPixels
        return window - sideWidth.getInt(panels) >= ThemeUi.dp(panels.context, MIN_CHAT_DP)
    }

    /** For turning the fix on or off while a panel is open. */
    private fun setFaded(panels: OverlappingPanelsLayout, faded: Boolean) {
        val chat = panels.findViewById<View>(chatId) ?: return
        chat.alpha = if (faded) 0.5f else 1f
        setShims(chat, if (faded) View.VISIBLE else View.GONE)
    }

    private fun setShims(view: View, visibility: Int) {
        if (view is InlineMediaView) {
            view.findViewById<View>(shimId)?.visibility = visibility
        } else if (view is ViewGroup) {
            var i = 0
            while (i < view.childCount) setShims(view.getChildAt(i++), visibility)
        }
    }

    private companion object {
        /** A phone held upright shows 48dp of the chat, or a bit over 100 on the widest ones. */
        const val MIN_CHAT_DP = 160
    }
}
