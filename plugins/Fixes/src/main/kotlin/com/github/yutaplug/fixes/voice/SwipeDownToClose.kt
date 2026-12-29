package com.github.yutaplug.fixes.voice

import android.app.Activity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.Window
import androidx.fragment.app.Fragment
import com.aliucord.Utils
import com.aliucord.api.SettingsAPI
import com.aliucord.patcher.Hook
import com.discord.widgets.voice.fullscreen.WidgetCallFullscreen
import com.discord.widgets.voice.fullscreen.WidgetCallPreviewFullscreen
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.FixPatcher
import com.github.yutaplug.fixes.ThemeUi
import com.google.android.material.bottomsheet.BottomSheetBehavior

/**
 * Part of [VoiceFix]: with [CLOSE] on, swiping down closes the call screen, or the one shown before joining, like the
 * arrow at its top does. You stay in the call. (Tapping a voice channel first opens a sheet, which Discord already
 * lets you swipe away.)
 *
 * The controls are in a layer over the people, so a list under it can't see every swipe. The touches are watched at
 * the screen's window instead, which takes them only once such a swipe has begun: everything else works as before.
 */
internal class SwipeDownToClose(
    private val patcher: FixPatcher,
    private val settings: SettingsAPI,
    private val isZoomed: () -> Boolean,
) {
    private var running = false

    fun start() {
        running = true
        // What the arrow at the top does. The first argument is whether to leave the call for one, and whether to go
        // back to the text channel for the other.
        watch(WidgetCallFullscreen::class.java, false)
        watch(WidgetCallPreviewFullscreen::class.java, true)
    }

    /** Screens that are still open keep their watcher, which then only passes touches on. */
    fun stop() {
        running = false
    }

    private fun isOn() = running && settings.getBool(CLOSE.key, CLOSE.default)

    private fun watch(type: Class<out Fragment>, first: Boolean) {
        val boolean = Boolean::class.javaPrimitiveType
        val finish = type.getDeclaredMethod("finishActivity", boolean, boolean).apply { isAccessible = true }
        patcher.patch(
            type.getDeclaredMethod("onViewBound", View::class.java),
            Hook { call ->
                val page = call.thisObject as Fragment
                val activity = page.activity ?: return@Hook
                val window = activity.window ?: return@Hook
                val before = window.callback ?: return@Hook
                val base = if (before is Watcher) before.base else before
                window.callback = Watcher(base, activity, call.args[0] as View) { finish.invoke(page, first, true) }
            },
        )
    }

    private enum class State { IGNORED, WAITING, DRAGGING, LET_GO }

    private inner class Watcher(
        val base: Window.Callback,
        private val activity: Activity,
        private val screen: View,
        private val close: () -> Unit,
    ) : Window.Callback by base {
        private val slop = ViewConfiguration.get(activity).scaledTouchSlop * 1.5f
        private val flingSpeed = ThemeUi.dp(activity, 800).toFloat()

        /** Swipes from here bring Android's status bar back while the call hides it. */
        private val edge = ThemeUi.dp(activity, 24)

        /** The app, which shows above the screen while it's dragged. */
        private val behind = SeeThroughScreen(activity, screen)

        private var state = State.IGNORED
        private var closed = false
        private var speed: VelocityTracker? = null
        private var downX = 0f
        private var downY = 0f
        private var startY = 0f

        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            if (closed) return true
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    forgetSpeed()
                    downX = event.rawX
                    downY = event.rawY
                    state = if (isOn() && downY > edge) State.WAITING else State.IGNORED
                    if (state == State.WAITING) speed = VelocityTracker.obtain()
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    if (state == State.WAITING) state = State.IGNORED
                    if (state == State.DRAGGING) slideBack()
                }
            }
            if (state == State.IGNORED) return base.dispatchTouchEvent(event)
            speed?.addMovement(event)
            if (event.actionMasked == MotionEvent.ACTION_MOVE) {
                if (state == State.WAITING && begins(event)) begin(event)
                if (state == State.DRAGGING) screen.translationY = Math.max(0f, event.y - startY)
            }
            val taken = state == State.DRAGGING || state == State.LET_GO
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                if (state == State.DRAGGING) {
                    if (event.actionMasked == MotionEvent.ACTION_UP && isFarEnough()) finish() else slideBack()
                }
                state = State.IGNORED
                forgetSpeed()
            }
            return taken || base.dispatchTouchEvent(event)
        }

        private fun forgetSpeed() {
            speed?.recycle()
            speed = null
        }

        /** The first real movement tells whether it's a swipe down, and where it started whether it's meant for this. */
        private fun begins(event: MotionEvent): Boolean {
            val across = Math.abs(event.rawX - downX)
            val down = event.rawY - downY
            if (across < slop && Math.abs(down) < slop) return false
            if (down > across * 1.5f && isFree(downX.toInt(), downY.toInt())) return true
            state = State.IGNORED
            return false
        }

        private fun begin(event: MotionEvent) {
            state = State.DRAGGING
            startY = event.y
            screen.animate().cancel()
            behind.open()
            // Whatever had the touch until now lets go, or it would count as a tap or a long press on it.
            val cancel = MotionEvent.obtain(event)
            cancel.action = MotionEvent.ACTION_CANCEL
            base.dispatchTouchEvent(cancel)
            cancel.recycle()
        }

        private fun isFarEnough(): Boolean {
            val tracker = speed ?: return false
            tracker.computeCurrentVelocity(1000)
            val velocity = tracker.yVelocity
            // Flicked back up, it stays.
            return if (Math.abs(velocity) > flingSpeed) velocity > 0 else screen.translationY > screen.height * 0.2f
        }

        /** Discord's own closing slides the whole screen down, from where it was let go. */
        private fun finish() {
            closed = true
            if (!activity.isFinishing) close()
        }

        private fun slideBack() {
            state = State.LET_GO
            // Not run when another swipe begins before it's back.
            screen.animate().translationY(0f).setDuration(SLIDE_MS).withEndAction { behind.close() }.start()
        }

        /** Nothing where the swipe started needs it for itself. */
        private fun isFree(x: Int, y: Int): Boolean {
            if (isZoomed()) return false
            // An activity or the floating camera can be on top of the call.
            val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return false
            var index = content.childCount - 1
            while (index >= 0) {
                val layer = content.getChildAt(index--)
                if (holdsScreen(layer)) break
                if (isTouched(layer, x, y)) return false
            }
            // Not Utils.getResId, see CallSwipe.
            val sheet = find(screen.resources.getIdentifier("voice_controls_sheet_view", "id", "com.discord"))
            if (sheet != null && sheet.isShown) {
                if (isIn(sheet, x, y)) return false
                if (BottomSheetBehavior.from(sheet).state == BottomSheetBehavior.STATE_EXPANDED) return false
            }
            // Held down while talking.
            val talk = find(Utils.getResId("call_floating_push_to_talk", "id"))
            if (talk != null && talk.isShown && isIn(talk, x, y)) return false
            return !canScrollUp(screen, x, y)
        }

        private fun find(id: Int): View? = if (id == 0) null else screen.findViewById(id)

        private fun holdsScreen(layer: View): Boolean {
            var view: Any? = screen
            while (view is View) {
                if (view === layer) return true
                view = view.parent
            }
            return false
        }

        /** Whether there's something of [view] there, and not only the empty layer it's placed in. */
        private fun isTouched(view: View, x: Int, y: Int): Boolean {
            if (view.visibility != View.VISIBLE || !isIn(view, x, y)) return false
            if (view !is ViewGroup || view.isClickable) return true
            var index = 0
            while (index < view.childCount) if (isTouched(view.getChildAt(index++), x, y)) return true
            return false
        }

        /** A list there that isn't at its top scrolls instead. */
        private fun canScrollUp(view: View, x: Int, y: Int): Boolean {
            if (view.visibility != View.VISIBLE || !isIn(view, x, y)) return false
            if (view.canScrollVertically(-1)) return true
            if (view !is ViewGroup) return false
            var index = 0
            while (index < view.childCount) if (canScrollUp(view.getChildAt(index++), x, y)) return true
            return false
        }

        private fun isIn(view: View, x: Int, y: Int): Boolean {
            val spot = IntArray(2)
            view.getLocationOnScreen(spot)
            return x >= spot[0] && y >= spot[1] && x < spot[0] + view.width && y < spot[1] + view.height
        }
    }

    companion object {
        val CLOSE = FixOption(
            "callSwipeDown",
            "Swipe down to close the call screen",
            "Swiping down on the people in a call goes back to the app, like in newer Discord. You stay in the call.",
            true,
        )

        private const val SLIDE_MS = 180L
    }
}
