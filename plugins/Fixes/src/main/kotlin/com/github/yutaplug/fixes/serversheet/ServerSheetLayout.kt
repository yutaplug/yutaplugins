package com.github.yutaplug.fixes.serversheet

import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.widget.NestedScrollView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.app.AppBottomSheet
import com.discord.widgets.guilds.profile.WidgetGuildProfileSheet
import com.github.yutaplug.fixes.Fix

/**
 * Three problems of the server sheet (tapping a server's name):
 * - It could open scrolled halfway down. Its content arrives after it opens, and the scroll view scrolls to keep a
 *   focused button in view as the buttons appear. Now the scroll view takes focus itself, and the sheet stays at the
 *   top while its content arrives, until you touch it.
 * - Its actions could be drawn over the banner: they hang below a Barrier, which sometimes ends up at the top of the
 *   sheet. They hang below the row of tabs (Boosts, Notifications, ...) instead.
 * - It could be see-through below its content, which alone has a background. The sheet gets it too.
 */
internal class ServerSheetLayout :
    Fix(
        "ServerSheetFix",
        "Server sheet",
        "Fixes the server sheet sometimes opening scrolled down, with its buttons over the banner, or see-through.",
    ) {
    /** Marks a sheet's scroll view with the [TopKeeper] holding it, so the touch hook can find it. */
    private val keeperTag by lazy { Utils.getResId("guild_profile_sheet_flipper", "id") }

    override fun start(context: Context) {
        patcher.patch(
            WidgetGuildProfileSheet::class.java.getDeclaredMethod("onViewCreated", View::class.java, Bundle::class.java),
            Hook { call -> (call.args[0] as? NestedScrollView)?.let { setUp(it) } },
        )
        patcher.patch(
            AppBottomSheet::class.java.getDeclaredMethod("onResume"),
            Hook { call ->
                if (call.thisObject !is WidgetGuildProfileSheet) return@Hook
                val scroller = (call.thisObject as WidgetGuildProfileSheet).view as? NestedScrollView ?: return@Hook
                scroller.post {
                    hangActions(scroller)
                    scroller.requestFocus()
                    scroller.scrollTo(0, 0)
                }
            },
        )
        // The first touch hands the sheet over to you.
        patcher.patch(
            NestedScrollView::class.java.getDeclaredMethod("onInterceptTouchEvent", MotionEvent::class.java),
            PreHook { call ->
                val touch = call.args[0] as MotionEvent
                if (touch.actionMasked == MotionEvent.ACTION_DOWN) {
                    keeperOf(call.thisObject as View)?.let { it.end() }
                }
            },
        )
    }

    override fun stop(context: Context) {}

    private fun keeperOf(view: View) = view.getTag(keeperTag) as? TopKeeper

    private fun setUp(scroller: NestedScrollView) {
        giveBackground(scroller)
        // Focus stays on the scroll view, so it never scrolls to show a focused button.
        scroller.isFocusableInTouchMode = true
        scroller.descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS
        keeperOf(scroller)?.end()
        TopKeeper(scroller)
    }

    /** The background of the sheet's content, on the scroll view and on the sheet's own frame. */
    private fun giveBackground(scroller: NestedScrollView) {
        val content = scroller.findViewById<View>(Utils.getResId("guild_profile_sheet_flipper", "id")) ?: return
        val background = content.background?.constantState ?: return
        scroller.background = background.newDrawable(scroller.resources).mutate()
        scroller.isFillViewport = true
        scroller.post {
            if (scroller.isAttachedToWindow) {
                scroller.rootView.findViewById<View>(Utils.getResId("design_bottom_sheet", "id"))?.background =
                    background.newDrawable(scroller.resources).mutate()
            }
        }
    }

    /** Hangs the actions below the row of tabs. A hidden row still has a place (under the content), so that works too. */
    private fun hangActions(scroller: NestedScrollView) {
        val actions = scroller.findViewById<View>(Utils.getResId("guild_profile_sheet_bottom_container", "id")) ?: return
        val tabs = scroller.findViewById<View>(Utils.getResId("guild_profile_sheet_tab_items", "id")) ?: return
        if (tabs.parent !== actions.parent || actions.parent !is ConstraintLayout) return
        val place = actions.layoutParams as? ConstraintLayout.LayoutParams ?: return
        val unset = ConstraintLayout.LayoutParams.UNSET
        if (place.topToBottom == tabs.id && place.topToTop == unset) return
        place.topToTop = unset
        place.topToBottom = tabs.id
        place.startToStart = ConstraintLayout.LayoutParams.PARENT_ID
        place.endToEnd = ConstraintLayout.LayoutParams.PARENT_ID
        place.width = 0
        actions.layoutParams = place
    }

    /**
     * Keeps a sheet scrolled to the top before every frame while its content arrives: until it's touched, or until
     * its content has kept its size for [SETTLE_MS].
     */
    private inner class TopKeeper(private val scroller: NestedScrollView) :
        ViewTreeObserver.OnPreDrawListener,
        View.OnLayoutChangeListener,
        View.OnAttachStateChangeListener {
        private val content: View? = scroller.findViewById(Utils.getResId("guild_profile_sheet_constraint_layout", "id"))
        private var settledAt = SystemClock.uptimeMillis() + SETTLE_MS
        private var ended = false

        init {
            scroller.setTag(keeperTag, this)
            scroller.viewTreeObserver.addOnPreDrawListener(this)
            scroller.addOnAttachStateChangeListener(this)
            content?.addOnLayoutChangeListener(this)
        }

        override fun onPreDraw(): Boolean {
            when {
                SystemClock.uptimeMillis() > settledAt -> end()
                scroller.scrollY != 0 -> scroller.scrollTo(0, 0)
            }
            return true
        }

        override fun onLayoutChange(v: View, left: Int, top: Int, right: Int, bottom: Int, oldLeft: Int, oldTop: Int, oldRight: Int, oldBottom: Int) {
            if (!started) return
            hangActions(scroller)
            if (bottom - top != oldBottom - oldTop) settledAt = SystemClock.uptimeMillis() + SETTLE_MS
        }

        override fun onViewAttachedToWindow(v: View) {}

        override fun onViewDetachedFromWindow(v: View) = end()

        fun end() {
            if (ended) return
            ended = true
            if (scroller.getTag(keeperTag) === this) scroller.setTag(keeperTag, null)
            val tree = scroller.viewTreeObserver
            if (tree.isAlive) tree.removeOnPreDrawListener(this)
            scroller.removeOnAttachStateChangeListener(this)
            // The actions still need placing after the hold, whenever the content changes.
            content?.removeOnLayoutChangeListener(this)
            content?.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> if (started) hangActions(scroller) }
        }
    }

    private companion object {
        const val SETTLE_MS = 1200L
    }
}
