package com.github.yutaplug.fixes.voice

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.fragment.app.Fragment
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.api.SettingsAPI
import com.aliucord.patcher.Hook
import com.aliucord.utils.RxUtils.subscribe
import com.discord.app.AppActivity
import com.discord.stores.StoreStream
import com.discord.stores.StoreVideoStreams
import com.discord.widgets.voice.fullscreen.WidgetCallFullscreen
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.FixPatcher
import com.github.yutaplug.fixes.OpenActivities
import rx.Subscription
import java.lang.ref.WeakReference

/**
 * Part of [VoiceFix]: someone's camera or screen share in a small window ([FloatingVideo]) once you leave the call
 * screen, until the call ends, the window is closed or the call screen is opened again. Android's own picture in
 * picture isn't possible: the app's manifest has to allow it.
 *
 * With [OVER_APPS] on and Android's permission it's a window over every app. Otherwise it's a view in Discord's own
 * screens, moved along to each one that opens, and gone while you're in another app.
 *
 * Everything here runs on the main thread. While the option is off, it only remembers which screen the call is on; the
 * stores and screens are followed from the call screen being opened until the call is over. [focused] is the person in
 * front on the call screen, to show them first.
 */
internal class FloatingCamera(
    private val patcher: FixPatcher,
    private val logger: Logger,
    private val settings: SettingsAPI,
    private val focused: () -> Long?,
) : Application.ActivityLifecycleCallbacks {
    private var following = false
    private val subscriptions = ArrayList<Subscription>()

    private var callScreen: WeakReference<Activity>? = null
    private var callVisible = false

    /** The screen in front, or null while another app is. */
    private var front: WeakReference<Activity>? = null

    private var streams: Map<Long, StoreVideoStreams.UserStreams> = emptyMap()
    private var shown: Long? = null
    private var closed = false
    private var window: FloatingVideo? = null

    fun start() {
        val screen = WidgetCallFullscreen::class.java
        patcher.patch(
            screen.getDeclaredMethod("onViewBoundOrOnResume"),
            Hook { call ->
                callScreen = WeakReference((call.thisObject as Fragment).requireActivity())
                callVisible = true
                closed = false
                shown = null
                if (wanted()) follow()
                update()
            },
        )
    }

    fun stop() = unfollow()

    /** Follows a change of [SHOW] or [OVER_APPS]. */
    fun apply() {
        if (!wanted()) {
            unfollow()
            return
        }
        val call = callScreen?.get() ?: return
        callVisible = OpenActivities.front() === call
        closed = false
        follow()
        soon()
    }

    private fun wanted() = settings.getBool(SHOW.key, SHOW.default)

    // region what to show

    private fun follow() {
        if (following) return
        following = true
        front = OpenActivities.front()?.let { WeakReference(it) }
        application().registerActivityLifecycleCallbacks(this)
        subscriptions.add(
            videoStreams().observeUserStreams().subscribe {
                val now = this
                Utils.mainThread.post {
                    if (following) {
                        streams = now
                        soon()
                    }
                }
            },
        )
        subscriptions.add(StoreStream.getVoiceChannelSelected().observeSelectedVoiceChannelId().subscribe { soon() })
    }

    /** Discord's store of who sends what, which changes only when someone's video starts or stops. Its getter is internal. */
    private fun videoStreams(): StoreVideoStreams {
        val holder = StoreStream::class.java.getDeclaredField("collector\$delegate").apply { isAccessible = true }
        val stores = (holder.get(null) as Lazy<*>).value
        val field = StoreStream::class.java.getDeclaredField("videoStreams").apply { isAccessible = true }
        return field.get(stores) as StoreVideoStreams
    }

    private fun unfollow() {
        if (!following) return
        following = false
        application().unregisterActivityLifecycleCallbacks(this)
        for (subscription in subscriptions) subscription.unsubscribe()
        subscriptions.clear()
        Utils.mainThread.removeCallbacks(refresh)
        streams = emptyMap()
        shown = null
        front = null
        hide()
    }

    private val refresh = Runnable { update() }

    /** A moment later, so going from one screen to the next, or turning the phone, is one change. */
    private fun soon() {
        Utils.mainThread.removeCallbacks(refresh)
        Utils.mainThread.postDelayed(refresh, SETTLE_MS)
    }

    private fun update() {
        if (!following) return
        val channel = StoreStream.getVoiceChannelSelected().selectedVoiceChannelId
        if (channel == 0L && !callVisible) {
            unfollow()
            return
        }
        val stream = if (callVisible || closed) null else streamToShow()
        val over = settings.getBool(OVER_APPS.key, OVER_APPS.default) && canDrawOver(Utils.appContext)
        val screen = front?.get()?.takeIf { !it.isFinishing && !it.isDestroyed }
        if (stream == null || (!over && screen == null)) {
            hide()
            return
        }
        try {
            val video = window ?: FloatingVideo(Utils.appContext, ::openCall, ::close).also { window = it }
            video.place(if (over) null else screen)
            video.play(stream)
        } catch (e: Throwable) {
            logger.error("Couldn't show the floating camera window", e)
            closed = true
            hide()
        }
    }

    /**
     * The video for the window: the person it already shows, else who was in front in the call, else a screen share
     * you're watching, else anyone with their camera on.
     */
    private fun streamToShow(): Int? {
        val me = StoreStream.getUsers().me?.id
        val others = streams.filter { it.key != me && videoOf(it.value) != null }
        val person = shown?.takeIf { it in others }
            ?: focused()?.takeIf { it in others }
            ?: others.entries.firstOrNull { it.value.applicationStreamId != null }?.key
            ?: others.keys.firstOrNull()
        shown = person
        return person?.let { videoOf(others.getValue(it)) }
    }

    private fun videoOf(streams: StoreVideoStreams.UserStreams): Int? =
        streams.applicationStreamId ?: streams.callStreamId

    private fun hide() {
        window?.release()
        window = null
    }

    // endregion

    // region the window's two buttons

    /** The X: gone until the call screen was opened again. */
    private fun close() {
        closed = true
        hide()
    }

    /** Brings the call screen back, or opens it again: Android keeps only one (`singleTask`). */
    private fun openCall() {
        val channel = StoreStream.getVoiceChannelSelected().selectedVoiceChannelId
        if (channel == 0L) return
        val context = Utils.appContext
        val intent = Intent(context, AppActivity.Call::class.java)
        intent.putExtra("com.discord.intent.extra.EXTRA_CHANNEL_ID", channel)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (e: Throwable) {
            logger.error("Couldn't open the call", e)
        }
    }

    // endregion

    // region following the screens

    private fun application() = Utils.appContext.applicationContext as Application

    override fun onActivityResumed(activity: Activity) {
        front = WeakReference(activity)
        soon()
    }

    // Not onActivityPaused: a system dialog over the call (asking for a permission, or to share the screen) pauses it
    // too, and a window over that dialog can keep it from taking taps.
    override fun onActivityStopped(activity: Activity) {
        if (callScreen?.get() === activity) callVisible = false
        if (front?.get() === activity) front = null
        soon()
    }

    override fun onActivityDestroyed(activity: Activity) {
        window?.leave(activity)
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}

    override fun onActivityStarted(activity: Activity) {}

    override fun onActivityPaused(activity: Activity) {}

    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}

    // endregion

    companion object {
        private const val SETTLE_MS = 300L

        val SHOW = FixOption(
            "floatingCamera",
            "Floating camera window",
            "When you leave the call screen, keep seeing someone's camera or screen share in a small window. Drag it " +
                "to move it, tap it to go back to the call.",
            false,
        )

        val OVER_APPS = FixOption(
            "floatingCameraOverApps",
            "Floating camera over other apps",
            "Keep that window when you switch to another app. Android asks you to allow \"Display over other apps\" first.",
            false,
        )

        private fun canDrawOver(context: Context) = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(context)

        /** Opens Android's "Display over other apps" page for the app, unless that's allowed already. */
        fun askToDrawOver(context: Context) {
            if (canDrawOver(context)) return
            val page = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
            try {
                context.startActivity(page.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                Utils.showToast("Allow Aliucord to display over other apps")
            } catch (_: Throwable) {
                Utils.showToast("Allow \"Display over other apps\" for Aliucord in Android's settings")
            }
        }
    }
}
