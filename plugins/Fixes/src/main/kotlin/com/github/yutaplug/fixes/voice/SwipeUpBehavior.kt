package com.github.yutaplug.fixes.voice

import android.content.Context
import android.view.MotionEvent
import android.view.View
import androidx.coordinatorlayout.widget.CoordinatorLayout
import com.aliucord.Utils
import com.discord.widgets.settings.WidgetSettingsVoice
import com.discord.widgets.voice.controls.VoiceControlsSheetView
import com.github.yutaplug.fixes.ThemeUi
import com.google.android.material.bottomsheet.BottomSheetBehavior

/**
 * Discord's bottom sheet, which also notices a swipe up that starts while the sheet is already fully open. The sheet
 * can't go further then, so it never used those. They count wherever they start on the sheet, also on its buttons,
 * except on Push to Talk, which is held down.
 */
internal class SwipeUpBehavior(context: Context, private val enabled: () -> Boolean) :
    BottomSheetBehavior<VoiceControlsSheetView>(context, null) {
    private val distance = ThemeUi.dp(context, 40)
    private val pushToTalk = Utils.getResId("push_to_talk_button", "id")

    /** This touch may still become the swipe. */
    private var watching = false

    /** This touch was the swipe: the rest of it is ignored. */
    private var used = false
    private var startX = 0f
    private var startY = 0f

    // Buttons under the finger get the touch first, and this sees it pass by.
    override fun onInterceptTouchEvent(
        parent: CoordinatorLayout,
        child: VoiceControlsSheetView,
        event: MotionEvent,
    ): Boolean {
        if (isSwipe(parent, child, event)) {
            cancelled(event) { super.onInterceptTouchEvent(parent, child, it) }
            openSettings(child)
            return true
        }
        return used || super.onInterceptTouchEvent(parent, child, event)
    }

    // Where there's no button, or once the sheet took the touch.
    override fun onTouchEvent(parent: CoordinatorLayout, child: VoiceControlsSheetView, event: MotionEvent): Boolean {
        if (isSwipe(parent, child, event)) {
            cancelled(event) { super.onTouchEvent(parent, child, it) }
            openSettings(child)
            return true
        }
        return used || super.onTouchEvent(parent, child, event)
    }

    private fun isSwipe(parent: CoordinatorLayout, child: VoiceControlsSheetView, event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                used = false
                startX = event.x
                startY = event.y
                watching = state == STATE_EXPANDED && enabled() && touches(parent, child, event) &&
                    !touches(parent, child.findViewById(pushToTalk), event)
            }
            MotionEvent.ACTION_MOVE -> if (watching) {
                val up = startY - event.y
                val aside = Math.abs(event.x - startX)
                // Sideways is the volume slider, and down closes the sheet.
                if (aside > distance || up < -distance) watching = false
                if (watching && up >= distance && up > aside * 2) {
                    watching = false
                    used = true
                    return true
                }
            }
            else -> watching = false
        }
        return false
    }

    private fun touches(parent: CoordinatorLayout, view: View?, event: MotionEvent): Boolean =
        view != null && view.isShown && parent.isPointInChildBounds(view, event.x.toInt(), event.y.toInt())

    /** Ends the touch for Discord's code, which puts a sheet it was dragging back in place. */
    private inline fun cancelled(event: MotionEvent, send: (MotionEvent) -> Unit) {
        val cancel = MotionEvent.obtain(event)
        cancel.action = MotionEvent.ACTION_CANCEL
        send(cancel)
        cancel.recycle()
    }

    private fun openSettings(child: View) = WidgetSettingsVoice.launch(child.context, null, false)
}
