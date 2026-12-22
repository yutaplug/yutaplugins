package com.github.yutaplug.fixes.searchkept

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Parcelable
import android.view.View
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.fragments.AppFragmentProxy
import com.aliucord.fragments.FragmentProxy
import com.discord.app.AppActivity
import com.discord.stores.StoreStream
import com.discord.widgets.media.WidgetMedia
import com.discord.widgets.search.WidgetSearch
import com.discord.widgets.tabs.WidgetTabsHost
import com.github.yutaplug.fixes.OpenActivities
import com.github.yutaplug.fixes.searchpreview.PreviewPage
import com.google.android.material.textfield.TextInputLayout
import java.lang.ref.WeakReference
import java.util.EnumMap

/**
 * The open search and the screens on top of it, as they were when last left. Only what's needed to open them again is
 * kept, never the screens themselves. Everything here runs on the main thread.
 */
internal class SearchScreens(private val logger: Logger) : Application.ActivityLifecycleCallbacks {
    /** In the order they can be on top of each other. */
    private enum class Kind { SEARCH, PREVIEW, MEDIA }

    /** [activity] is null once Android closed the screen, and until it's really made again. */
    private class Left(val intent: Intent, var activity: WeakReference<Activity>?) {
        var text: String? = null
        var place: Parcelable? = null

        /** The preview's channel and message. */
        var preview: Pair<Long, Long>? = null
    }

    private val handler = Handler(Looper.getMainLooper())
    private val left = EnumMap<Kind, Left>(Kind::class.java)

    private var front: WeakReference<Activity>? = OpenActivities.front()?.let { WeakReference(it) }

    /** The main screen, from being opened with the app's icon until the search or what was on it is open again. */
    private var returningTo: WeakReference<AppActivity>? = null
    private var opened = false

    /** Discord didn't get to clear the search, so [forget] has to when it doesn't come back. */
    private var uncleared = false

    /** What the search screen that's made next gets back. */
    private var text: String? = null
    private var place: Parcelable? = null

    private val giveUp = Runnable {
        if (returningTo != null) {
            logger.warn("The search didn't open again")
            forget()
        }
    }

    /** Android is closing the screens above [main], or already has. */
    fun openedFromIcon(main: AppActivity) {
        if (left[Kind.SEARCH] == null || main.d() != WidgetTabsHost::class.java) return
        returningTo = WeakReference(main)
        opened = false
        handler.removeCallbacks(giveUp)
        handler.postDelayed(giveUp, GIVE_UP_AFTER)
        handler.post { reopen() }
    }

    /** Whether the search, or something opened from it, is still open below [main]. */
    fun isUnder(main: Activity): Boolean = left[Kind.SEARCH] != null &&
        left.values.any { screen ->
            val activity = screen.activity?.get()
            activity != null && !activity.isFinishing && !activity.isDestroyed && activity.taskId == main.taskId
        }

    /** Asked when Discord is about to clear the search: true when it was Android that closed it. */
    fun keepResults(): Boolean {
        val search = left[Kind.SEARCH] ?: return false
        if (search.activity != null) return false
        uncleared = true
        return true
    }

    fun takeText(): String? = text.also { text = null }

    fun takePlace(): Parcelable? = place.also { place = null }

    fun forget() {
        handler.removeCallbacks(giveUp)
        returningTo = null
        left.clear()
        text = null
        place = null
        if (uncleared) {
            uncleared = false
            StoreStream.getSearch().clear()
        }
    }

    private fun reopen() {
        val main = returningTo?.get() ?: return
        // The closed search has to be gone first, or it would clear the new one's results.
        if (opened || main.isFinishing || left.values.any { it.activity?.get() != null }) return
        val search = left[Kind.SEARCH] ?: return
        opened = true
        text = search.text
        place = search.place
        val intents = ArrayList<Intent>()
        for (screen in left.values) {
            screen.preview?.let { (channel, message) ->
                // Aliucord hands a page to its screen once, by this id.
                FragmentProxy.fragments[screen.intent.getStringExtra(PAGE_ID)] = PreviewPage(channel, message)
            }
            intents.add(Intent(screen.intent).setFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION))
        }
        // Android makes only the last one now, and the ones below it when they're gone back to.
        try {
            main.startActivities(intents.toTypedArray())
        } catch (e: Throwable) {
            logger.error("Couldn't open the search again", e)
            forget()
        }
    }

    private fun kindOf(activity: Activity): Kind? = when ((activity as? AppActivity)?.d()) {
        WidgetSearch::class.java -> Kind.SEARCH
        AppFragmentProxy::class.java -> Kind.PREVIEW
        WidgetMedia::class.java -> Kind.MEDIA
        else -> null
    }

    /** Called each time a screen is left, but not when it's closed. */
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {
        if (activity.isFinishing) return
        val kind = kindOf(activity) ?: return
        val screen = Left(Intent(activity.intent), WeakReference(activity))
        when (kind) {
            Kind.SEARCH -> {
                val input = activity.findViewById<View>(Utils.getResId("widget_search_input", "id")) as? TextInputLayout
                val list = activity.findViewById<View>(Utils.getResId("search_results_list", "id")) as? RecyclerView
                screen.text = input?.editText?.text?.toString().orEmpty()
                screen.place = list?.layoutManager?.onSaveInstanceState()
            }
            Kind.PREVIEW -> screen.preview = previewIn(activity as AppActivity) ?: return
            Kind.MEDIA -> {}
        }
        left[kind] = screen
    }

    /** The message shown when [activity] is the search preview, null for any other plugin's page. */
    private fun previewIn(activity: AppActivity): Pair<Long, Long>? {
        val proxy = activity.supportFragmentManager.findFragmentByTag(AppFragmentProxy::class.java.name) as? AppFragmentProxy
        return (proxy?.getmFragment() as? PreviewPage)?.let { Pair(it.channelId, it.messageId) }
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
        val kind = kindOf(activity) ?: return
        val screen = left[kind] ?: return
        screen.activity = WeakReference(activity)
        if (kind == Kind.SEARCH) uncleared = false
        if (opened) {
            returningTo = null
            handler.removeCallbacks(giveUp)
        }
    }

    override fun onActivityResumed(activity: Activity) {
        front = WeakReference(activity)
        // Back on the main screen: whatever was above it is closed.
        if (returningTo == null && left.isNotEmpty() && (activity as? AppActivity)?.d() == WidgetTabsHost::class.java) forget()
    }

    override fun onActivityPaused(activity: Activity) {
        if (front?.get() === activity) front = null
    }

    override fun onActivityDestroyed(activity: Activity) {
        val entry = left.entries.firstOrNull { it.value.activity?.get() === activity } ?: return
        // Turned sideways, for example: it's made again right away.
        if (activity.isChangingConfigurations) return
        // The user closes a screen while the app is in front, Android while it isn't.
        if (activity.isFinishing && (returningTo != null || front?.get() == null)) {
            entry.value.activity = null
            if (returningTo != null) handler.post { reopen() }
        } else {
            left.remove(entry.key)
        }
    }

    override fun onActivityStarted(activity: Activity) {}

    override fun onActivityStopped(activity: Activity) {}

    private companion object {
        const val PAGE_ID = "AC_FRAGMENT_ID"
        const val GIVE_UP_AFTER = 5000L
    }
}
