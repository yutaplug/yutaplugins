package com.github.yutaplug.fixes.screenrefresh

import android.view.View
import android.view.ViewGroup
import com.aliucord.Utils
import com.discord.panels.OverlappingPanelsLayout

/**
 * The home screen's side panels decide once, when they're made, which side each one opens from, by the language the
 * screen has at that moment. When the screen's direction is put right afterwards, the panels are laid out on their
 * new sides but still open with the old swipes: the member list came with a swipe to the right.
 */
internal object HomePanels {
    private val type = OverlappingPanelsLayout::class.java
    private val leftToRight by lazy { type.getDeclaredField("isLeftToRight").apply { isAccessible = true } }
    private val center by lazy { type.getDeclaredField("centerPanel").apply { isAccessible = true } }
    private val startMoved by lazy { type.getDeclaredMethod("handleStartPanelWidthUpdate").apply { isAccessible = true } }
    private val endMoved by lazy { type.getDeclaredMethod("handleEndPanelWidthUpdate").apply { isAccessible = true } }

    /** Makes the panels under [root] open for [direction]. Returns whether they were turned around. */
    fun turn(root: View, direction: Int): Boolean {
        val panels = root.findViewById<View>(Utils.getResId("overlapping_panels", "id")) as? OverlappingPanelsLayout
            ?: return false
        val wanted = direction == View.LAYOUT_DIRECTION_LTR
        if (leftToRight.getBoolean(panels) == wanted) return false
        leftToRight.setBoolean(panels, wanted)
        swapMargins(panels)
        // Not laid out yet: the panels work out their positions then.
        if (center.get(panels) == null) return true
        // Each of these moves the chat along if it's where that panel's open position was. The two positions trade
        // places, so the open panel goes last, or the other one would take the moved chat for its own.
        if (panels.selectedPanel == OverlappingPanelsLayout.Panel.END) {
            startMoved.invoke(panels)
            endMoved.invoke(panels)
        } else {
            endMoved.invoke(panels)
            startMoved.invoke(panels)
        }
        return true
    }

    /** WidgetHome leaves a gap on the member list's outer side, also by the language at that moment. */
    private fun swapMargins(panels: View) {
        val list = panels.findViewById<View>(Utils.getResId("main_panel_right_rounded_container", "id")) ?: return
        val params = list.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        params.setMargins(params.rightMargin, params.topMargin, params.leftMargin, params.bottomMargin)
        list.layoutParams = params
    }
}
