package com.github.yutaplug.fixes.voice

import android.app.Activity
import android.app.ActivityOptions
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.View
import com.aliucord.Logger

/**
 * Shows the screen behind [activity] around [page] while that's dragged away ([SwipeDownToClose]). Android doesn't draw
 * what's behind a solid screen, so it's told that this one isn't solid, only for as long as that's needed: the screen
 * behind costs as much as if it was open.
 */
internal class SeeThroughScreen(private val activity: Activity, private val page: View) {
    /** What was behind the page, to put back. Null while the screen is solid. */
    private var backgrounds: ArrayList<Pair<View, Drawable?>>? = null
    private var windowBackground: Drawable? = null

    /** Where Android doesn't allow it, what's around the page is black. */
    fun open() {
        if (backgrounds != null) return
        // With nothing of Discord behind it, like after opening the call from a notification, the phone's home screen
        // would show.
        if (activity.isTaskRoot || !setSolid(false)) {
            (page.parent as? View)?.setBackgroundColor(Color.BLACK)
            return
        }
        val root = activity.window.decorView
        val changed = ArrayList<Pair<View, Drawable?>>()
        var view = page.parent as? View
        while (view != null && view !== root) {
            changed.add(Pair(view, view.background))
            view.background = null
            view = view.parent as? View
        }
        backgrounds = changed
        windowBackground = root.background
        // The window's own, as that also has Android treat its pixels as see-through.
        activity.window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
    }

    /** Once the page covers everything again. */
    fun close() {
        val changed = backgrounds ?: return
        backgrounds = null
        for ((view, background) in changed) view.background = background
        activity.window.setBackgroundDrawable(windowBackground ?: ColorDrawable(Color.BLACK))
        windowBackground = null
        setSolid(true)
    }

    private fun setSolid(solid: Boolean): Boolean = try {
        if (Build.VERSION.SDK_INT >= 30) {
            activity.setTranslucent(!solid)
        } else if (solid) {
            // Before Android 11 apps could do the same, but only through these hidden methods.
            Activity::class.java.getDeclaredMethod("convertFromTranslucent").apply { isAccessible = true }.invoke(activity)
            true
        } else {
            val listener = Class.forName("android.app.Activity\$TranslucentConversionListener")
            Activity::class.java.getDeclaredMethod("convertToTranslucent", listener, ActivityOptions::class.java)
                .apply { isAccessible = true }
                .invoke(activity, null, null) as? Boolean ?: true
        }
    } catch (e: Throwable) {
        logger.warn("Couldn't change whether the call screen is see-through: $e")
        false
    }

    private companion object {
        val logger = Logger("Fixes/SeeThroughScreen")
    }
}
