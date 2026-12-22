package com.github.yutaplug.fixes.christmas

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import android.view.ViewGroup
import com.aliucord.Utils
import com.github.yutaplug.fixes.BuildConfig
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.OpenActivities
import java.lang.ref.WeakReference
import java.util.Calendar

/**
 * On December 25 it snows over the app each time it starts, with a "Ho ho ho". A surprise: it's not in the settings
 * ([secret]) until it has played once, and from then on its switch turns it off. A test build (`-PchristmasTest`)
 * always shows the switch, and plays it on any day.
 */
internal class ChristmasFix :
    Fix(
        "Christmas",
        "Christmas surprise",
        "Snow and a \"Ho ho ho\" each time the app starts on December 25. Merry Christmas!",
    ),
    Application.ActivityLifecycleCallbacks {
    override val secret: Boolean get() = !BuildConfig.CHRISTMAS_TEST && !settings.getBool(REVEALED, false)

    private var application: Application? = null

    /** The snow on screen, held by its window. */
    private var snow: WeakReference<SnowView>? = null

    /** When the snow began, or 0: Discord may remake its screen soon after startup, and the snow goes on there. */
    private var beganAt = 0L
    private var tries = 0
    private val sound = HoHoHo()
    private val attempt = Runnable { tryToShow() }

    override fun start(context: Context) {
        beganAt = 0L
        if (!BuildConfig.CHRISTMAS_TEST && !isNearChristmas(Calendar.getInstance())) return
        val app = context.applicationContext as? Application ?: return
        app.registerActivityLifecycleCallbacks(this)
        application = app
        schedule(STEADY_MS)
    }

    override fun stop(context: Context) {
        finish()
        sound.stop()
        val view = snow?.get()
        snow = null
        if (view != null) Utils.mainThread.post { (view.parent as? ViewGroup)?.removeView(view) }
    }

    /** Nothing more to show until the next start. */
    private fun finish() {
        Utils.mainThread.removeCallbacks(attempt)
        application?.unregisterActivityLifecycleCallbacks(this)
        application = null
    }

    private fun schedule(delay: Long) {
        tries = 0
        Utils.mainThread.removeCallbacks(attempt)
        Utils.mainThread.postDelayed(attempt, delay)
    }

    private fun tryToShow() {
        if (application == null) return
        // Not yet: the next screen that comes to the front asks again.
        if (beganAt == 0L && !BuildConfig.CHRISTMAS_TEST && !isChristmas(Calendar.getInstance())) return
        try {
            val elapsed = if (beganAt == 0L) 0L else SystemClock.uptimeMillis() - beganAt
            if (elapsed >= SnowView.LENGTH_MS) {
                finish()
                return
            }
            if (snow?.get()?.isAttachedToWindow == true) {
                // Still falling: look again once it's over, in case its screen closes before that.
                Utils.mainThread.postDelayed(attempt, SnowView.LENGTH_MS - elapsed)
                return
            }
            val activity = OpenActivities.front()
            val window = activity?.window?.peekDecorView() as? ViewGroup
            if (activity == null || window == null || !window.hasWindowFocus()) {
                // A popup may be over the screen, or the app was started by a notification. The next screen that comes
                // to the front tries again, so this doesn't go on for long.
                if (++tries < MAX_TRIES) Utils.mainThread.postDelayed(attempt, RETRY_MS)
                return
            }
            if (beganAt == 0L) {
                beganAt = SystemClock.uptimeMillis()
                sound.play(activity.applicationContext, resources, logger)
            }
            val view = SnowView(activity.applicationContext, beganAt, SnowView.colorFor(activity))
            window.addView(view, ViewGroup.LayoutParams(-1, -1))
            snow = WeakReference(view)
            reveal()
            Utils.mainThread.postDelayed(attempt, SnowView.LENGTH_MS - elapsed)
        } catch (e: Throwable) {
            logger.error("Could not show the snow", e)
            finish()
        }
    }

    /** The surprise is out: shows the switch from now on, on whatever a test build saved for it. */
    private fun reveal() {
        if (!secret) return
        settings.remove("enabled_$id")
        settings.setBool(REVEALED, true)
    }

    override fun onActivityResumed(activity: Activity) = schedule(if (beganAt == 0L) STEADY_MS else 0L)

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}

    override fun onActivityStarted(activity: Activity) {}

    override fun onActivityPaused(activity: Activity) {}

    override fun onActivityStopped(activity: Activity) {}

    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}

    override fun onActivityDestroyed(activity: Activity) {}

    companion object {
        private const val REVEALED = "christmasRevealed"

        /** How long a screen is in front before the snow starts. */
        private const val STEADY_MS = 800L
        private const val RETRY_MS = 500L
        private const val MAX_TRIES = 40

        fun isChristmas(day: Calendar): Boolean =
            day.get(Calendar.MONTH) == Calendar.DECEMBER && day.get(Calendar.DAY_OF_MONTH) == 25

        /**
         * The day before counts too: a notification can start the app then, and it's opened on the 25th. On any other
         * day the fix does nothing at all.
         */
        private fun isNearChristmas(day: Calendar): Boolean {
            if (isChristmas(day)) return true
            val tomorrow = day.clone() as Calendar
            tomorrow.add(Calendar.DAY_OF_MONTH, 1)
            return isChristmas(tomorrow)
        }
    }
}
