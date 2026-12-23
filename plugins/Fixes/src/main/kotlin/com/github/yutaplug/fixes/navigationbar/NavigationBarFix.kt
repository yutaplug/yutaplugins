package com.github.yutaplug.fixes.navigationbar

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.view.Window
import androidx.annotation.RequiresApi
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.app.AppActivity
import com.discord.app.AppBottomSheet
import com.discord.app.AppDialog
import com.discord.models.domain.ModelUserSettings
import com.discord.stores.StoreStream
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.OpenActivities
import java.util.WeakHashMap

/**
 * Discord draws its screens under Android's navigation bar and leaves the bar see-through. Behind the back, home and
 * recents buttons (not the gesture line) Android then lays a tint of its own, so they can always be seen: 40% black, and
 * since Android 14 half of a dark shade of the wallpaper's color (`system_neutral2_900`), a grey or blue bar in a black
 * theme. Android is told to leave it out. The buttons are white, so in the light theme it stays.
 */
internal class NavigationBarFix :
    Fix(
        "NavigationBar",
        "Navigation bar color",
        "Android's bar with the back, home and recent apps buttons has the color of the screen above it in dark " +
            "themes, like in newer Discord, instead of a grey or bluish one. For Android 12 and later, and not needed " +
            "with gestures.",
    ) {
    /** The screens whose tint was taken away. */
    private val cleared = WeakHashMap<Activity, Boolean>()

    override fun start(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        (Utils.appContext.applicationContext as Application).registerActivityLifecycleCallbacks(screens)
        for (screen in OpenActivities.all()) clear(screen)
        // Sheets and full-screen dialogs have a window, and so a tint, of their own.
        patcher.patch(
            AppBottomSheet::class.java.getDeclaredMethod("onResume"),
            Hook { call -> (call.thisObject as AppBottomSheet).dialog?.window?.let { clear(it) } },
        )
        patcher.patch(
            AppDialog::class.java.getDeclaredMethod("onResume"),
            Hook { call -> (call.thisObject as AppDialog).dialog?.window?.let { clear(it) } },
        )
    }

    override fun stop(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        (Utils.appContext.applicationContext as Application).unregisterActivityLifecycleCallbacks(screens)
        for (screen in ArrayList(cleared.keys)) screen.window?.isNavigationBarContrastEnforced = true
        cleared.clear()
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun clear(screen: Activity) {
        if (screen is AppActivity && screen.window?.let { clear(it) } == true) cleared[screen] = true
    }

    /** Whether there was a tint to take away. Another theme makes Discord's screens again, so it's never put back here. */
    @RequiresApi(Build.VERSION_CODES.Q)
    private fun clear(window: Window): Boolean {
        if (!window.isNavigationBarContrastEnforced) return false
        if (StoreStream.getUserSettingsSystem().theme == ModelUserSettings.THEME_LIGHT) return false
        window.isNavigationBarContrastEnforced = false
        return true
    }

    private val screens = object : Application.ActivityLifecycleCallbacks {
        @RequiresApi(Build.VERSION_CODES.Q)
        override fun onActivityStarted(activity: Activity) = clear(activity)

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}

        override fun onActivityResumed(activity: Activity) {}

        override fun onActivityPaused(activity: Activity) {}

        override fun onActivityStopped(activity: Activity) {}

        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}

        override fun onActivityDestroyed(activity: Activity) {}
    }
}
