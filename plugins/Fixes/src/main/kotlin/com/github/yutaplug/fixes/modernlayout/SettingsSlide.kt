package com.github.yutaplug.fixes.modernlayout

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.drawable.ColorDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.interpolator.view.animation.LinearOutSlowInInterpolator
import com.aliucord.Utils
import com.discord.utilities.accessibility.AccessibilityUtils
import com.discord.widgets.tabs.NavigationTab

/**
 * Your settings slide up over the tab you were on, and down again, like in newer Discord. 126.21 shows one tab and
 * hides the others at once, so the one that goes away is kept for the moment it takes. The time and curve are those
 * of 126.21's own screens that slide up.
 */
internal class SettingsSlide(private val bar: View, private val onEnd: () -> Unit) {
    private var last: Any? = null
    private var move: Move? = null

    val isRunning get() = move != null

    private fun page(name: String): View? {
        val id = Utils.getResId("widget_tabs_host_$name", "id")
        return if (id == 0) null else (bar.parent as? View)?.findViewById(id)
    }

    private fun pageOf(tab: Any?): View? = when (tab) {
        NavigationTab.HOME -> page("home")
        NavigationTab.FRIENDS -> page("friends")
        NavigationTab.MENTIONS -> page("mentions")
        NavigationTab.SETTINGS -> page("user_settings")
        else -> null
    }

    /** After each of Discord's updates of the tabs, which show and hide the pages again. */
    fun follow(selected: Any?, slides: Boolean) {
        val before = last
        last = selected
        if (before == selected) {
            move?.kept?.visibility = View.VISIBLE
            return
        }
        stop()
        if (before == null || !slides || !bar.isShown || AccessibilityUtils.INSTANCE.isReducedMotionEnabled) return
        val settings = pageOf(NavigationTab.SETTINGS) ?: return
        val other = when (NavigationTab.SETTINGS) {
            selected -> pageOf(before)
            before -> pageOf(selected)
            else -> null
        } ?: return
        Move(settings, other, selected == NavigationTab.SETTINGS).also { move = it }.start()
    }

    fun stop() {
        move?.end()
    }

    /** Whether nothing shows through [page]. */
    private fun covers(page: View): Boolean {
        val back = page.background ?: (page as? ViewGroup)?.getChildAt(0)?.background
        return back is ColorDrawable && back.color ushr 24 == 0xFF
    }

    private inner class Move(private val settings: View, private val other: View, private val opens: Boolean) {
        /** With a see-through theme, two pages over each other can't be read: the settings fade too, on their own. */
        private val covers = covers(settings)

        /** The page Discord has hidden already. */
        val kept: View? = if (!opens) settings else if (covers) other else null

        private val host = page("nav_host") as? ViewGroup
        private val around = host?.parent as? ViewGroup
        private val clips = booleanArrayOf(host?.clipChildren != false, around?.clipChildren != false)
        private val height = (around ?: settings).height.toFloat()
        private val animator = ValueAnimator.ofFloat(0f, 1f)

        fun start() {
            kept?.visibility = View.VISIBLE
            val params = other.layoutParams
            if (kept === other && other === pageOf(NavigationTab.HOME) && params is FrameLayout.LayoutParams) {
                // Only the lists go on behind the bar: every other page ends above it. This keeps them as tall as they
                // were while the settings are over them, so they stay put.
                params.bottomMargin = -bar.height
                other.layoutParams = params
                host?.clipChildren = false
                around?.clipChildren = false
            }
            put(0f)
            animator.duration = DURATION
            animator.interpolator = LinearOutSlowInInterpolator()
            animator.addUpdateListener { put(it.animatedValue as Float) }
            animator.addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) = end()
            })
            animator.start()
        }

        private fun put(done: Float) {
            val open = if (opens) done else 1f - done
            settings.translationY = height * (1f - open)
            if (!covers) settings.alpha = open
        }

        fun end() {
            if (move !== this) return
            move = null
            animator.cancel()
            settings.translationY = 0f
            settings.alpha = 1f
            if (kept != null && kept !== pageOf(last)) kept.visibility = View.GONE
            (other.layoutParams as? FrameLayout.LayoutParams)?.let {
                if (it.bottomMargin < 0) {
                    it.bottomMargin = 0
                    other.layoutParams = it
                    host?.clipChildren = clips[0]
                    around?.clipChildren = clips[1]
                }
            }
            onEnd()
        }
    }

    private companion object {
        /** 126.21's `animation_time_slide`, in milliseconds. */
        const val DURATION = 220L
    }
}
