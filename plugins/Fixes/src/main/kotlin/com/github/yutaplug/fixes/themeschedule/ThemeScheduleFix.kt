package com.github.yutaplug.fixes.themeschedule

import android.app.Activity
import android.app.Application
import android.app.TimePickerDialog
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.view.View
import androidx.lifecycle.Lifecycle
import com.aliucord.Utils
import com.aliucord.fragments.SelectDialog
import com.aliucord.patcher.PreHook
import com.discord.app.AppActivity
import com.discord.models.domain.ModelPayload
import com.discord.models.domain.ModelUserSettings
import com.discord.models.domain.auth.ModelLoginResult
import com.discord.stores.StoreStream
import com.discord.stores.StoreUserSettingsSystem
import com.discord.views.CheckedSetting
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixAction
import com.github.yutaplug.fixes.OpenActivities
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.github.yutaplug.fixes.newthemes.DiscordTheme
import com.github.yutaplug.fixes.newthemes.ScheduledTheme
import java.util.Calendar

/**
 * Another theme for a part of the day. It's only laid over the usual theme, on this device: the account's theme and the
 * one picked in Appearance stay as they are, and show again after it.
 *
 * With New themes running, that fix draws it: it asks for [active] wherever it uses its picked theme. Without it,
 * Discord is given its own light, dark or black theme here, with the usual one kept under [USUAL_KEY] meanwhile.
 *
 * It changes only while one of Discord's screens is in front, as each screen is made again in the new theme: a screen
 * restarted in the background confuses Discord's connection (see New themes), and a plugin's page, this fix's options
 * too, closes when it's restarted. Those wait for the next of Discord's screens.
 */
internal class ThemeScheduleFix :
    Fix(
        "ThemeSchedule",
        "Scheduled theme",
        "Shows another theme between two times of the day, like a black one from 00:00 to 7:00, and your usual theme " +
            "for the rest of it. Only on this device: the theme saved to your account stays the same. With New themes " +
            "on you can pick any of its themes, also the Nitro ones, and otherwise Discord's own light, dark and black.",
    ) {
    /** The theme showing because of its time, or null while the usual one is. */
    @Volatile var active: ScheduledTheme? = null
        private set

    @Volatile private var on = false

    /** Whether the app was brought in line with [active] since the fix started. */
    private var applied = false

    private var watching = false

    private val timer = Handler(Looper.getMainLooper())
    private val check = Runnable { update() }

    override val fixActions: List<FixAction>
        get() = listOf(
            FixAction(
                "Theme",
                "The theme to show between these times. Changes here show once you leave the plugin settings. On " +
                    "Android 10 and older, New themes' colors need an app restart each time the theme changes.",
                shows = { labelOf(theme()) },
            ) { pickTheme(it) },
            FixAction("From", "When it starts, by your phone's clock.", shows = { timeText(period().start) }) { pickTime(it, true) },
            FixAction("Until", "When your usual theme is back.", shows = { timeText(period().end) }) { pickTime(it, false) },
        )

    override fun start(context: Context) {
        on = true
        applied = false
        patchDiscordThemes()
        followScreens()
        checkSoon()
    }

    private fun followScreens() {
        if (watching) return
        (Utils.appContext.applicationContext as Application).registerActivityLifecycleCallbacks(watch)
        watching = true
    }

    /**
     * At app start: brings Discord's usual theme back if this was turned off during a scheduled one, and the app closed
     * before any of Discord's screens was in front again.
     */
    fun restoreLeftover() {
        if (on || usual() == null) return
        followScreens()
        checkSoon()
    }

    /** The usual theme comes back right away, or when one of Discord's screens is in front again. */
    override fun stop(context: Context) {
        on = false
        checkSoon()
    }

    /**
     * New themes is starting and needs to know which theme to load. At app start that's before this fix has started.
     */
    fun prepare() {
        if (!started && !on && plugin.isFixActive(this)) active = due()
    }

    /** The name of Discord's usual theme while New themes is off and a scheduled one shows, or null. */
    fun usual(): String? = settings.getString(USUAL_KEY, "").takeIf { it.isNotEmpty() }

    /** New themes stopped, which had [legacy] as Discord's usual theme: from now on it's kept here. */
    fun takeOver(legacy: String) {
        if (active != null) settings.setString(USUAL_KEY, legacy)
    }

    /** The user's own gradient changed: while it's the scheduled one showing, that's the new one from now on. */
    fun gradientChanged() {
        if (active?.value == ScheduledTheme.OWN_GRADIENT) active = theme()
    }

    /** Says that a theme picked now shows later, if a scheduled one is showing. */
    fun tellPicked(): Boolean {
        val theme = active ?: return false
        Utils.showToast("Scheduled theme shows ${labelOf(theme)} until ${timeText(period().end)}. The theme you picked shows after that.", true)
        return true
    }

    // region time

    private fun theme(): ScheduledTheme = 
        ScheduledTheme.byValue(settings.getString(THEME_KEY, ScheduledTheme.ONYX.value), plugin.newThemes.own())

    private fun period() = DayPeriod(settings.getInt(FROM_KEY, 0), settings.getInt(UNTIL_KEY, 7 * 60))

    private fun due(): ScheduledTheme? = if (period().contains(Calendar.getInstance())) theme() else null

    private fun checkSoon() {
        timer.removeCallbacks(check)
        timer.post(check)
    }

    /** Shows the theme that's due, if one of Discord's screens is in front; if not, the next one asks again. */
    private fun update() {
        timer.removeCallbacks(check)
        val front = OpenActivities.front() as? AppActivity ?: return
        if (front.lifecycle.currentState != Lifecycle.State.RESUMED || isPluginPage(front)) return
        val now = if (on) due() else null
        if (!applied || !on || now?.value != active?.value) {
            active = now
            applied = true
            try {
                apply()
            } catch (e: Throwable) {
                logger.error("Couldn't change the theme", e)
            }
        }
        if (on) {
            timer.postDelayed(check, period().untilChange(Calendar.getInstance()))
        } else if (watching) {
            (Utils.appContext.applicationContext as Application).unregisterActivityLifecycleCallbacks(watch)
            watching = false
        }
    }

    private fun apply() {
        if (plugin.newThemes.started) {
            plugin.newThemes.scheduleChanged()
            // It has the usual theme itself.
            if (usual() != null) settings.setString(USUAL_KEY, "")
            return
        }
        val theme = active
        val usual = usual()
        if (theme != null) {
            if (usual == null) settings.setString(USUAL_KEY, StoreStream.getUserSettingsSystem().theme)
            DiscordTheme.set(theme.legacy, logger)
        } else if (usual != null) {
            settings.setString(USUAL_KEY, "")
            DiscordTheme.set(usual, logger)
        }
    }

    /** Whether [activity] is a page opened through Aliucord, which can't be made again. */
    private fun isPluginPage(activity: Activity): Boolean = activity.intent?.hasExtra("AC_FRAGMENT_ID") == true

    private val watch = object : Application.ActivityLifecycleCallbacks {
        // The clock may have been changed too, or have passed a change while the phone slept, which stops the timer.
        override fun onActivityResumed(activity: Activity) = checkSoon()

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
        override fun onActivityStarted(activity: Activity) {}
        override fun onActivityPaused(activity: Activity) {}
        override fun onActivityStopped(activity: Activity) {}
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
        override fun onActivityDestroyed(activity: Activity) {}
    }

    // endregion

    // region Discord's own themes, while New themes is off

    /**
     * The usual theme can change while a scheduled one shows: from the account's settings (they come with every
     * connection), or picked in Appearance. It's noted, and Discord keeps the scheduled one.
     */
    private fun patchDiscordThemes() {
        val system = StoreUserSettingsSystem::class.java
        patcher.patch(
            system.getDeclaredMethod("handleUserSettingsUpdate", ModelUserSettings::class.java),
            PreHook { incoming(it.args[0]) },
        )
        patcher.patch(
            system.getDeclaredMethod("handleConnectionOpen", ModelPayload::class.java),
            PreHook { incoming((it.args[0] as ModelPayload).userSettings) },
        )
        patcher.patch(
            system.getDeclaredMethod("handleLoginResult", ModelLoginResult::class.java),
            PreHook { incoming((it.args[0] as ModelLoginResult).userSettings) },
        )
        // Not the public setTheme: it's so small that it may be inlined into its caller.
        patcher.patch(
            system.getDeclaredMethod("setThemeInternal", String::class.java, Boolean::class.javaPrimitiveType, Function0::class.java),
            PreHook {
                // Only a theme picked in Appearance is to be synced; its callback, which saves it, still runs.
                if (it.args[1] != true) return@PreHook
                val theme = shownHere() ?: return@PreHook
                settings.setString(USUAL_KEY, it.args[0] as String)
                it.args[0] = theme.legacy
                Utils.mainThread.post {
                    tellPicked()
                    markShown(theme.legacy)
                }
            },
        )
    }

    /** The scheduled theme, when it's Discord's own theme that shows it. */
    private fun shownHere(): ScheduledTheme? = if (on && applied && !plugin.newThemes.started) active else null

    private fun incoming(model: Any?) {
        if (model == null) return
        val theme = shownHere() ?: return
        try {
            val field = model.javaClass.getDeclaredField("theme").apply { isAccessible = true }
            val name = field.get(model) as? String ?: return
            if (!StoreStream.getUserSettingsSystem().getIsThemeSyncEnabled()) return
            // The black theme is only this device's: the account has it as dark.
            val keepsBlack = name == ModelUserSettings.THEME_DARK && usual() == ModelUserSettings.THEME_PURE_EVIL
            if (!keepsBlack) settings.setString(USUAL_KEY, name)
            field.set(model, theme.legacy)
        } catch (e: Throwable) {
            logger.error("Couldn't read the theme from your settings", e)
        }
    }

    /** Appearance marks a theme as soon as it's tapped: marks the one showing again, as Discord does. */
    private fun markShown(legacy: String) {
        val screen = OpenActivities.front() ?: return
        val light = legacy == ModelUserSettings.THEME_LIGHT
        mark(screen, "settings_appearance_theme_light_radio", light)
        mark(screen, "settings_appearance_theme_dark_radio", !light)
        mark(screen, "settings_appearance_theme_pure_evil_switch", legacy == ModelUserSettings.THEME_PURE_EVIL)
    }

    private fun mark(screen: Activity, id: String, checked: Boolean) {
        // Without calling its listener.
        (screen.findViewById<View>(Utils.getResId(id, "id")) as? CheckedSetting)?.g(checked, false)
    }

    // endregion

    // region options

    private fun choices(): List<ScheduledTheme> =
        if (plugin.isFixActive(plugin.newThemes)) ScheduledTheme.all(plugin.newThemes.own()) else ScheduledTheme.OWN

    /** What [theme] is called; one of New themes' while that's off is shown as the one of Discord's it becomes. */
    private fun labelOf(theme: ScheduledTheme): String {
        val choices = choices()
        val shown = choices.firstOrNull { it.value == theme.value } ?: choices.firstOrNull { it.legacy == theme.legacy }
        return (shown ?: theme).label
    }

    private fun pickTheme(context: Context) {
        val manager = ChannelListParts.activityOf(context)?.supportFragmentManager ?: return
        val choices = choices()
        SelectDialog().apply {
            title = "Theme"
            items = choices.map { it.label }.toTypedArray()
            onResultListener = { which ->
                settings.setString(THEME_KEY, choices[which].value)
                optionsChanged()
            }
        }.show(manager, "FixesScheduledTheme")
    }

    /** Android's time picker, as Discord 126.21 uses it for scheduled events. */
    private fun pickTime(context: Context, from: Boolean) {
        val period = period()
        val current = if (from) period.start else period.end
        TimePickerDialog(
            context,
            { _, hour, minute ->
                val picked = hour * 60 + minute
                if (picked == (if (from) period.end else period.start)) {
                    Utils.showToast("It can't start and end at the same time")
                } else {
                    settings.setInt(if (from) FROM_KEY else UNTIL_KEY, picked)
                    optionsChanged()
                }
            },
            current / 60,
            current % 60,
            DateFormat.is24HourFormat(context),
        ).show()
    }

    private fun optionsChanged() {
        refreshOptionsPage()
        if (on) checkSoon()
    }

    private fun timeText(minute: Int): String {
        val time = Calendar.getInstance()
        time.set(Calendar.HOUR_OF_DAY, minute / 60)
        time.set(Calendar.MINUTE, minute % 60)
        return DateFormat.getTimeFormat(Utils.appContext).format(time.time)
    }

    // endregion

    private companion object {
        const val THEME_KEY = "themeScheduleTheme"
        const val FROM_KEY = "themeScheduleFrom"
        const val UNTIL_KEY = "themeScheduleUntil"
        const val USUAL_KEY = "themeScheduleUsual"
    }
}
