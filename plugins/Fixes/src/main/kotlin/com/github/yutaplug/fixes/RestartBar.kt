package com.github.yutaplug.fixes

import android.app.Activity
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.api.PatcherAPI
import com.aliucord.patcher.PreHook
import com.google.android.material.snackbar.Snackbar

/**
 * A bar at the bottom of a screen with a Restart button, above Discord's bottom tabs, or above the phone's navigation
 * bar and keyboard where there are no tabs. A plain snackbar covers the tabs.
 *
 * Aliucord's own "A restart is required" bar ([Utils.promptRestart]), which its pages, Fixes and other plugins all use,
 * is shown this way too ([patch]), always on.
 */
internal object RestartBar {
    private val logger = Logger("Fixes/RestartBar")

    /**
     * Shows [Utils.promptRestart]'s bar as this one, on the screen in front: Aliucord uses [Utils.appActivity], which
     * can be a closed screen. Its shorter versions all end up in the one with every argument, hooked here.
     */
    fun patch(patcher: PatcherAPI) {
        val method = Utils::class.java.declaredMethods
            .filter { it.name == "promptRestart" && it.parameterTypes.firstOrNull() == String::class.java }
            .maxByOrNull { it.parameterTypes.size }
        if (method == null) {
            logger.warn("Aliucord's restart bar wasn't found")
            return
        }
        patcher.patch(
            method,
            PreHook { call ->
                // A plugin can ask for the bar at the top, where nothing is covered.
                val position = call.args.getOrNull(1) as? Int ?: Gravity.BOTTOM
                val message = call.args[0] as? String
                val screen = OpenActivities.front()
                if (position != Gravity.BOTTOM || message == null || screen == null) return@PreHook
                call.result = null
                // Updaters ask from their own thread.
                Utils.mainThread.post {
                    try {
                        show(screen, message)
                    } catch (e: Throwable) {
                        logger.error("Couldn't show the restart bar", e)
                        Utils.showToast(message)
                    }
                }
            },
        )
    }

    fun show(activity: Activity, message: String) {
        val content = activity.findViewById<ViewGroup>(android.R.id.content)
            ?: throw IllegalStateException("The screen has no content")
        val holder = FrameLayout(activity)
        // Made before the holder has a parent: a snackbar goes into the outermost frame it finds above its view.
        val bar = Snackbar.make(holder, message, Snackbar.LENGTH_INDEFINITE)
            .setAction("Restart") { Utils.restartAliucord(it.context) }
        val place = Place(content, holder)
        // The holder is moved as a whole, so the bar must not make room for the navigation bar itself.
        holder.setOnApplyWindowInsetsListener { _, insets ->
            place.lastInset = insets.systemWindowInsetBottom
            insets.consumeSystemWindowInsets()
        }
        holder.addOnAttachStateChangeListener(place)
        holder.setOnHierarchyChangeListener(object : ViewGroup.OnHierarchyChangeListener {
            override fun onChildViewAdded(parent: View, child: View) {}

            override fun onChildViewRemoved(parent: View, child: View) {
                Utils.mainThread.post { content.removeView(holder) }
            }
        })
        content.addView(
            holder,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        bar.show()
    }

    /**
     * Keeps the holder's bottom edge on top of what's at the bottom of the screen, following the tabs as they slide
     * away when a chat opens. Checked before each frame, only while the bar is there.
     */
    private class Place(private val content: ViewGroup, private val holder: View) :
        ViewTreeObserver.OnPreDrawListener,
        View.OnAttachStateChangeListener {
        var lastInset = 0
        private val at = IntArray(2)
        private val tabs: View? = content.findViewById(Utils.getResId("widget_tabs_host_bottom_navigation_view", "id"))

        override fun onViewAttachedToWindow(view: View) {
            view.viewTreeObserver.addOnPreDrawListener(this)
        }

        override fun onViewDetachedFromWindow(view: View) {
            view.viewTreeObserver.removeOnPreDrawListener(this)
        }

        override fun onPreDraw(): Boolean {
            content.getLocationInWindow(at)
            val bottom = at[1] + content.height
            val root = content.rootView
            val inset = if (Build.VERSION.SDK_INT >= 23) root.rootWindowInsets?.systemWindowInsetBottom ?: 0 else lastInset
            var edge = Math.min(bottom, root.height - inset)
            if (tabs != null && tabs.height > 0 && tabs.isShown) {
                tabs.getLocationInWindow(at)
                edge = Math.min(edge, at[1])
            }
            val move = Math.min(0, edge - bottom).toFloat()
            if (holder.translationY != move) holder.translationY = move
            return true
        }
    }
}
