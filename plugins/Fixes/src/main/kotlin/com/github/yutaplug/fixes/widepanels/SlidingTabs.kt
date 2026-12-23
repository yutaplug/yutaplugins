package com.github.yutaplug.fixes.widepanels

import android.view.View
import com.aliucord.Utils
import com.discord.panels.OverlappingPanelsLayout

/**
 * The bar with Discord's tabs, moved by the channel list on wide screens: it comes in from the same side, as far as the
 * list is open. Discord moves it up over the chat box instead, which a phone's chat has nearly left by then.
 *
 * With the list closed, the bar is left the way Discord hides it: in place, but below the screen.
 */
internal object SlidingTabs {
    private val barId by lazy { Utils.getResId("widget_tabs_host_bottom_navigation_view", "id") }
    private val homeId by lazy { Utils.getResId("widget_tabs_host_home", "id") }
    private val chatId by lazy { Utils.getResId("panel_center", "id") }
    private val openPosition by lazy {
        OverlappingPanelsLayout::class.java.getDeclaredField("startPanelOpenedCenterPanelX").apply { isAccessible = true }
    }

    fun barIn(root: View): View? = root.findViewById(barId)

    /** What has the panels in it, which only shows on the Home tab. */
    fun homeIn(root: View): View? = root.findViewById(homeId)

    /** How far the channel list is open, from 0 to 1. The chat is to the left of its place with the member list open. */
    fun progress(panels: OverlappingPanelsLayout): Float {
        val now = panels.findViewById<View>(chatId)?.x ?: return 0f
        val open = openPosition.getFloat(panels)
        if (now == 0f || open == 0f) return 0f
        return Math.max(0f, Math.min(now / open, 1f))
    }

    /** Puts [bar] where it belongs for how far the channel list is open. */
    fun follow(panels: OverlappingPanelsLayout, bar: View) {
        // Not laid out yet.
        if (bar.width == 0 || bar.height == 0) return
        val open = progress(panels)
        if (open == 0f) {
            bar.translationX = 0f
            bar.translationY = bar.height.toFloat()
            return
        }
        // The chat moves to the left in right-to-left languages.
        val side = if (openPosition.getFloat(panels) < 0f) 1 else -1
        bar.translationX = side * (1f - open) * bar.width
        bar.translationY = 0f
        if (bar.visibility != View.VISIBLE) bar.visibility = View.VISIBLE
    }
}
