package com.github.yutaplug.fixes.expandedsheets

import android.content.Context
import com.aliucord.patcher.Hook
import com.github.yutaplug.fixes.Fix
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog

/**
 * Menus that slide up from the bottom (a message's long-press actions, channel and user sheets, and the rest) open
 * half-way and need a swipe up to see everything, which is awkward with a mouse or trackpad. This opens them fully,
 * and without the half-way stop on the way down, so one swipe down (or a tap outside) closes them. Discord already
 * opens some of its own sheets this way (skip collapsed, then expanded); this does it for every sheet.
 */
internal class ExpandedSheetsFix :
    Fix(
        "ExpandedSheets",
        "Open menus fully",
        "Menus that slide up from the bottom, like a message's long-press actions, open all the way instead of half-way, " +
            "so you don't have to swipe them up. Handy with a mouse or keyboard.",
    ) {
    override fun start(context: Context) {
        // Runs every time a sheet's dialog is shown, after Material's own start (which only reopens a hidden sheet).
        patcher.patch(
            BottomSheetDialog::class.java.getDeclaredMethod("onStart"),
            Hook { call ->
                val behavior = (call.thisObject as BottomSheetDialog).behavior
                behavior.skipCollapsed = true
                if (behavior.state != BottomSheetBehavior.STATE_EXPANDED) behavior.state = BottomSheetBehavior.STATE_EXPANDED
            },
        )
    }

    override fun stop(context: Context) {}
}
