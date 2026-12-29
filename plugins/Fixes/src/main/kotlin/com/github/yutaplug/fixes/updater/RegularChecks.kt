package com.github.yutaplug.fixes.updater

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.SystemClock
import com.aliucord.Utils

/**
 * Checks for updates again while the app stays open, or when it's opened again without having been closed, once the last
 * check is as long ago as picked in the Updater's settings. It has a timer only while a screen is in front.
 */
internal class RegularChecks(private val check: () -> Unit) : Application.ActivityLifecycleCallbacks {
    private val application get() = Utils.appContext.applicationContext as Application
    private val timer = Runnable { checkIfDue() }

    /** By the time since the phone started, or 0. A check that fails doesn't count as [Updater.lastCheck]. */
    private var triedAt = 0L

    fun start() {
        application.registerActivityLifecycleCallbacks(this)
        // A screen may be in front already. If none is, this runs once at most.
        plan()
    }

    fun stop() {
        application.unregisterActivityLifecycleCallbacks(this)
        Utils.mainThread.removeCallbacks(timer)
    }

    /** A check is running that wasn't started from here. */
    fun tried() {
        triedAt = SystemClock.elapsedRealtime()
    }

    private fun checkIfDue() {
        val wait = untilDue() ?: return
        if (wait > 0L) {
            plan()
            return
        }
        tried()
        check()
        plan()
    }

    private fun plan() {
        Utils.mainThread.removeCallbacks(timer)
        val wait = untilDue() ?: return
        Utils.mainThread.postDelayed(timer, wait)
    }

    /** How long until the next check, 0 when it's due, or null when there won't be one. */
    private fun untilDue(): Long? {
        val every = Updater.checkAgainHours * HOUR_MS
        if (every <= 0L || !Updater.setting(Updater.CHECK_ON_STARTUP, true)) return null
        val age = System.currentTimeMillis() - Updater.lastCheck
        // Below 0 when the phone's clock was set back since.
        val byAge = if (age < 0L) 0L else every - age
        val byTry = if (triedAt == 0L) 0L else triedAt + RETRY_MS - SystemClock.elapsedRealtime()
        return Math.max(0L, Math.max(byAge, byTry))
    }

    override fun onActivityResumed(activity: Activity) = plan()

    override fun onActivityPaused(activity: Activity) = Utils.mainThread.removeCallbacks(timer)

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}

    override fun onActivityStarted(activity: Activity) {}

    override fun onActivityStopped(activity: Activity) {}

    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}

    override fun onActivityDestroyed(activity: Activity) {}

    private companion object {
        const val HOUR_MS = 3_600_000L

        /** How long to leave GitHub alone after a check, also one that failed. */
        const val RETRY_MS = HOUR_MS
    }
}
