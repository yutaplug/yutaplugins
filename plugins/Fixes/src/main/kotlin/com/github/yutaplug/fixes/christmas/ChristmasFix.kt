package com.github.yutaplug.fixes.christmas

import android.app.Activity
import android.app.Application
import android.app.DatePickerDialog
import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import android.text.format.DateUtils
import android.view.ViewGroup
import com.aliucord.Utils
import com.github.yutaplug.fixes.BuildConfig
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixAction
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.OpenActivities
import java.lang.ref.WeakReference
import java.util.Calendar
import java.util.Random

/**
 * On December 25, or the day picked in its options, there are Christmas effects ([Scene]) over the app each time it
 * starts, with a "Ho ho ho". A surprise: it's not in the settings ([secret]) until it has played once, and from then on
 * its switch turns it off. A test build (`-PchristmasTest`) always shows the switch, and plays it on any day.
 */
internal class ChristmasFix :
    Fix(
        "Christmas",
        "Christmas surprise",
        "Snow or other effects and a \"Ho ho ho\" each time the app starts on December 25, or on the day you celebrate. " +
            "Merry Christmas!",
    ),
    Application.ActivityLifecycleCallbacks {
    override val secret: Boolean get() = !BuildConfig.CHRISTMAS_TEST && !settings.getBool(REVEALED, false)

    private var application: Application? = null

    /** The effects on screen, held by its window. */
    private var view: WeakReference<SceneView>? = null

    /** The effects that are playing, kept to go on in the next screen, or null before they began. */
    private var effects: List<Effect>? = null

    /** When they began: Discord may remake its screen soon after startup, and they go on there. */
    private var beganAt = 0L

    /** Whether the ones that are playing go on for as long as the app is open. */
    private var lasting = false

    /** The effect that was just turned on in the settings: it's shown on any day, without the sound. */
    private var sample: Scene? = null
    private var tries = 0

    /** Whether the sound has played since the start. */
    private var played = false
    private val sound = HoHoHo()
    private val attempt = Runnable { tryToShow() }

    private val anyDayOption = FixOption(
        "christmasAnyDay",
        "Any day",
        "Plays on every day of the year, not only on the date below.",
        default = false,
    )
    private val endlessOption = FixOption(
        "christmasEndless",
        "Keep going",
        "The effects go on for as long as the app is open, not only for a few seconds when it starts. This uses more " +
            "battery.",
        default = false,
    )
    private val soundOption = FixOption(
        "christmasSound",
        "Sound",
        "A \"Ho ho ho\" once each time the app starts, unless your phone is on silent.",
        default = true,
    )
    private val randomOption = FixOption(
        "christmasRandom",
        "Random effects",
        "Each time the app starts, picks ${Scene.PICKED} of the effects turned on below. When this is off, all of them " +
            "show together.",
        default = true,
    )

    override val fixOptions: List<FixOption> =
        listOf(anyDayOption, endlessOption, soundOption, randomOption) + Scene.values().map { it.option }

    override val fixActions: List<FixAction>
        get() = listOf(
            FixAction(
                "Date",
                "The day it plays on each year, like December 24 if that's when you celebrate.",
                shows = { dateText() },
                under = anyDayOption,
            ) { pickDate(it) },
        )

    /** The day it plays on, as month * 100 + day. */
    private fun date(): Int = settings.getInt(DATE, DECEMBER_25)

    /** [date] in this year. */
    private fun thisYears(): Calendar = Calendar.getInstance().apply {
        val date = date()
        set(Calendar.DAY_OF_MONTH, 1)
        set(Calendar.MONTH, date / 100 - 1)
        set(Calendar.DAY_OF_MONTH, dayIn(this, date))
    }

    private fun dateText(): String = DateUtils.formatDateTime(
        Utils.appContext,
        thisYears().timeInMillis,
        DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_NO_YEAR,
    )

    /** Android's date picker, which 126.21 uses itself for scheduled events, with only this year's days. */
    private fun pickDate(context: Context) {
        val current = thisYears()
        val dialog = DatePickerDialog(
            context,
            { _, _, month, day ->
                val picked = (month + 1) * 100 + day
                if (picked != date()) {
                    settings.setInt(DATE, picked)
                    refreshOptionsPage()
                    // Shows the effects if that's today, and ends them if it isn't anymore.
                    if (!playsOnAnyDay()) plugin.restartFix(this)
                }
            },
            current.get(Calendar.YEAR),
            current.get(Calendar.MONTH),
            current.get(Calendar.DAY_OF_MONTH),
        )
        current.set(Calendar.DAY_OF_YEAR, 1)
        dialog.datePicker.minDate = current.timeInMillis
        current.set(Calendar.DAY_OF_YEAR, current.getActualMaximum(Calendar.DAY_OF_YEAR))
        dialog.datePicker.maxDate = current.timeInMillis
        dialog.show()
    }

    private fun playsOnAnyDay(): Boolean = BuildConfig.CHRISTMAS_TEST || isOptionOn(anyDayOption)

    private fun playsToday(): Boolean = playsOnAnyDay() || isChristmas(Calendar.getInstance(), date())

    override fun start(context: Context) {
        played = false
        if (playsOnAnyDay() || isNearChristmas(Calendar.getInstance(), date())) begin(context, STEADY_MS)
    }

    private fun begin(context: Context, delay: Long) {
        val app = context.applicationContext as? Application ?: return
        app.registerActivityLifecycleCallbacks(this)
        application = app
        schedule(delay)
    }

    override fun stop(context: Context) {
        finish()
        sound.stop()
        Utils.mainThread.post { removeView() }
    }

    /** Applied at once: what's turned on is shown or heard. */
    override fun onOptionChanged(option: FixOption) {
        val on = isOptionOn(option)
        when {
            option === soundOption -> if (on) sound.play(Utils.appContext, resources, logger) else sound.stop()
            option === anyDayOption -> if (on) super.onOptionChanged(option) else if (!playsToday()) stop(Utils.appContext)
            option === endlessOption -> if (!on) stop(Utils.appContext) else if (playsToday()) show(null)
            on && option !== randomOption -> show(Scene.values().first { it.option === option })
            // Only an effect being tried out was showing.
            sample != null && !lasting -> stop(Utils.appContext)
            effects != null -> show(null)
        }
    }

    /** Shows the effects from the settings, with [tried] among them or alone. */
    private fun show(tried: Scene?) {
        sample = tried
        if (application == null) begin(Utils.appContext, 0L) else playAgain()
    }

    /** Starts over with the effects that are turned on now. */
    private fun playAgain() {
        removeView()
        effects = null
        lasting = false
        schedule(0L)
    }

    private fun chosen(): List<Scene> {
        val on = Scene.values().filter { isOptionOn(it.option) }
        val tried = sample
        return when {
            !isOptionOn(randomOption) -> on
            tried != null && !lasting -> listOf(tried)
            else -> Scene.pick(on, tried, Random())
        }
    }

    private fun removeView() {
        val old = view?.get()
        view = null
        (old?.parent as? ViewGroup)?.removeView(old)
    }

    /** Nothing more to show until the next start. */
    private fun finish() {
        Utils.mainThread.removeCallbacks(attempt)
        application?.unregisterActivityLifecycleCallbacks(this)
        application = null
        effects = null
        lasting = false
        sample = null
    }

    private fun schedule(delay: Long) {
        tries = 0
        Utils.mainThread.removeCallbacks(attempt)
        Utils.mainThread.postDelayed(attempt, delay)
    }

    private fun tryToShow() {
        if (application == null) return
        // Not yet: the next screen that comes to the front asks again.
        if (effects == null && sample == null && !playsToday()) return
        try {
            val elapsed = if (effects == null) 0L else SystemClock.uptimeMillis() - beganAt
            if (!lasting && elapsed >= SceneView.LENGTH_MS) {
                finish()
                return
            }
            val activity = OpenActivities.front()
            val window = activity?.window?.peekDecorView() as? ViewGroup
            if (window != null && view?.get()?.parent === window) {
                // Still there: look again once it's over, in case its screen closes before that.
                if (!lasting) Utils.mainThread.postDelayed(attempt, SceneView.LENGTH_MS - elapsed)
                return
            }
            // Once it has begun, it goes on in every screen at once, which has no focus yet as it opens.
            if (activity == null || window == null || (effects == null && !window.hasWindowFocus())) {
                // A popup may be over the screen, or the app was started by a notification. The next screen that comes
                // to the front tries again, so this doesn't go on for long.
                if (++tries < MAX_TRIES) Utils.mainThread.postDelayed(attempt, RETRY_MS)
                return
            }
            var playing = effects
            if (playing == null) {
                val density = activity.resources.displayMetrics.density
                // An effect tried out on another day ends as usual.
                lasting = isOptionOn(endlessOption) && playsToday()
                playing = chosen().map { it.make(density, lasting) }
                effects = playing
                beganAt = SystemClock.uptimeMillis()
                if (!played && sample == null) {
                    played = true
                    if (isOptionOn(soundOption)) sound.play(activity.applicationContext, resources, logger)
                }
            }
            // Only the screen in front has them, so the ones behind it have nothing to draw.
            removeView()
            if (playing.isNotEmpty()) {
                val shown = SceneView(activity.applicationContext, playing, beganAt, SceneView.isLight(activity), lasting)
                window.addView(shown, ViewGroup.LayoutParams(-1, -1))
                view = WeakReference(shown)
            }
            reveal()
            if (!lasting) Utils.mainThread.postDelayed(attempt, SceneView.LENGTH_MS - elapsed)
        } catch (e: Throwable) {
            logger.error("Could not show the effects", e)
            finish()
        }
    }

    /** The surprise is out: shows the switch from now on, on whatever a test build saved for it. */
    private fun reveal() {
        if (!secret) return
        settings.remove("enabled_$id")
        settings.setBool(REVEALED, true)
    }

    override fun onActivityResumed(activity: Activity) = schedule(if (effects == null) STEADY_MS else 0L)

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}

    override fun onActivityStarted(activity: Activity) {}

    override fun onActivityPaused(activity: Activity) {}

    override fun onActivityStopped(activity: Activity) {}

    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}

    override fun onActivityDestroyed(activity: Activity) {}

    companion object {
        private const val REVEALED = "christmasRevealed"

        /** How long a screen is in front before the effects start. */
        private const val STEADY_MS = 800L
        private const val RETRY_MS = 500L
        private const val MAX_TRIES = 40

        /** The day picked in the options, as month * 100 + day. */
        private const val DATE = "christmasDate"
        const val DECEMBER_25 = 1225

        /** Whether [day] is [date], given as month * 100 + day. */
        fun isChristmas(day: Calendar, date: Int): Boolean =
            day.get(Calendar.MONTH) == date / 100 - 1 && day.get(Calendar.DAY_OF_MONTH) == dayIn(day, date)

        /** [date]'s day in [month]: February 29 is the 28th in most years. */
        private fun dayIn(month: Calendar, date: Int): Int =
            Math.min(date % 100, month.getActualMaximum(Calendar.DAY_OF_MONTH))

        /**
         * The day before counts too: a notification can start the app then, and it's opened on the day itself. On any
         * other day the fix does nothing at all.
         */
        private fun isNearChristmas(day: Calendar, date: Int): Boolean {
            if (isChristmas(day, date)) return true
            val tomorrow = day.clone() as Calendar
            tomorrow.add(Calendar.DAY_OF_MONTH, 1)
            return isChristmas(tomorrow, date)
        }
    }
}
