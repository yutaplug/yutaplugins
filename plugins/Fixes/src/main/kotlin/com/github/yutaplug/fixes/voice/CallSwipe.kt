package com.github.yutaplug.fixes.voice

import android.view.View
import androidx.coordinatorlayout.widget.CoordinatorLayout
import com.aliucord.api.SettingsAPI
import com.aliucord.patcher.PreHook
import com.discord.widgets.voice.controls.VoiceControlsSheetView
import com.discord.widgets.voice.fullscreen.WidgetCallFullscreen
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.FixPatcher

/**
 * With [OPEN] on, a second swipe up on a call's controls opens the Voice & Video settings. The controls are a bottom
 * sheet, and what moves it is an object on its layout parameters: the call screen gets [SwipeUpBehavior] there, right
 * before Discord looks that object up. One hook, run once per call screen, and no touch code is hooked.
 */
internal class CallSwipe(private val patcher: FixPatcher, private val settings: SettingsAPI) {
    private var running = false

    fun start() {
        running = true
        patcher.patch(
            WidgetCallFullscreen::class.java.getDeclaredMethod("onViewBound", View::class.java),
            PreHook { call ->
                val screen = call.args[0] as View
                // Not Utils.getResId: it remembers names without their type, and the controls' layout has this name
                // too. The soundboard and Activities then got this id as the layout, and their buttons were gone.
                val id = screen.resources.getIdentifier("voice_controls_sheet_view", "id", "com.discord")
                val sheet = screen.findViewById<View>(id) as? VoiceControlsSheetView
                val params = sheet?.layoutParams as? CoordinatorLayout.LayoutParams
                if (params != null) params.behavior = SwipeUpBehavior(sheet.context, ::isOn)
            },
        )
    }

    private fun isOn() = running && settings.getBool(OPEN.key, OPEN.default)

    /** Call screens that are still open keep their behavior, which then only does what Discord's does. */
    fun stop() {
        running = false
    }

    companion object {
        val OPEN = FixOption(
            "callSwipeSettings",
            "Swipe up for voice settings",
            "In a call, swiping up on the controls shows more of them, as usual. Swiping up again opens the Voice & " +
                "Video settings, like in newer Discord.",
            false,
        )
    }
}
