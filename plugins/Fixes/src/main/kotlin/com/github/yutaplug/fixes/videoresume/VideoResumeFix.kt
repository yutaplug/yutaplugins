package com.github.yutaplug.fixes.videoresume

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import com.aliucord.patcher.PreHook
import com.discord.api.message.attachment.MessageAttachment
import com.discord.api.message.embed.MessageEmbed
import com.discord.player.AppMediaPlayer
import com.discord.player.MediaSource
import com.discord.widgets.chat.list.InlineMediaView
import com.discord.widgets.media.WidgetMedia
import com.discord.widgets.media.WidgetMediaViewModel
import com.github.yutaplug.fixes.Fix
import de.robv.android.xposed.XC_MethodHook

/**
 * Opening a video that's playing in the chat in fullscreen starts it over from the beginning in Discord 126.21;
 * newer Discord carries on where it was.
 *
 * Where each chat video was is saved (by the video's address) when its player is let go: the chat pausing as the
 * viewer opens over it, the video being hidden or scrolled away. That works however the viewer is opened (Discord's
 * own launch, or a plugin like GroupMedia building the screen itself). Discord's launch also reads the chat's players
 * directly, before anything else runs. The viewer then starts its video at the saved point instead of at 0.
 *
 * The viewer saves where it was too when it closes, so opening the same video again carries on there. A video that
 * played to its end, or was left more than [MAX_AGE_MS] ago, starts over.
 */
internal class VideoResumeFix :
    Fix(
        "VideoResume",
        "Fullscreen videos",
        "Opening a video in fullscreen carries on from where it was playing in the chat, or where you left it the " +
            "last time you opened it, instead of starting over from the beginning.",
    ) {
    private class Spot(val position: Long, val savedAt: Long)

    /** Where videos were when their players were let go (in the chat or the viewer), by address. */
    private val spots = HashMap<String, Spot>()

    private val playerField by lazy {
        InlineMediaView::class.java.getDeclaredField("appMediaPlayer").apply { isAccessible = true }
    }
    private val viewerPlayerField by lazy {
        WidgetMedia::class.java.getDeclaredField("appMediaPlayer").apply { isAccessible = true }
    }
    private val viewModelGetter by lazy {
        WidgetMedia::class.java.getDeclaredMethod("getViewModel").apply { isAccessible = true }
    }

    override fun start(context: Context) {
        // The public ways InlineMediaView releases its player (all through its small private
        // clearPlayerAndSubscriptions, which isn't hooked: ART may inline it).
        val inline = InlineMediaView::class.java
        val beforeRelease = PreHook { call -> remember(call.thisObject as InlineMediaView) }
        patcher.patch(inline.getDeclaredMethod("onPause"), beforeRelease)
        patcher.patch(inline.getDeclaredMethod("onViewDetachedFromWindow", View::class.java), beforeRelease)
        patcher.patch(
            inline.getDeclaredMethod("onVisibilityChanged", View::class.java, Integer.TYPE),
            PreHook { call -> if (call.args[1] != View.VISIBLE) remember(call.thisObject as InlineMediaView) },
        )

        // Before anything that replaces the viewer's launch (it only reads the chat).
        val launching = object : XC_MethodHook(PRIORITY_HIGHEST) {
            override fun beforeHookedMethod(param: MethodHookParam) {
                try {
                    rememberAll(param.args[0] as Context)
                } catch (e: Throwable) {
                    logger.error("Could not read the chat's videos", e)
                }
            }
        }
        val launcher = WidgetMedia.Companion::class.java
        patcher.patch(launcher.getDeclaredMethod("launch", Context::class.java, MessageAttachment::class.java), launching)
        patcher.patch(launcher.getDeclaredMethod("launch", Context::class.java, MessageEmbed::class.java), launching)

        // The viewer starts its player from its view model's position when it's shown.
        patcher.patch(
            WidgetMedia::class.java.getDeclaredMethod("onViewBoundOrOnResume"),
            PreHook { call ->
                try {
                    carryOn(call.thisObject as WidgetMedia)
                } catch (e: Throwable) {
                    logger.error("Could not continue the video", e)
                }
            },
        )
        // The viewer closing (or the app going to the background): where it was, for the next viewer of that video.
        patcher.patch(
            WidgetMedia::class.java.getDeclaredMethod("onPause"),
            PreHook { call ->
                try {
                    remember(viewerPlayerField.get(call.thisObject) as AppMediaPlayer?)
                } catch (e: Throwable) {
                    logger.error("Could not save where the video was", e)
                }
            },
        )
    }

    override fun stop(context: Context) {
        synchronized(spots) { spots.clear() }
    }

    private fun remember(view: InlineMediaView) {
        try {
            remember(playerField.get(view) as AppMediaPlayer?)
        } catch (e: Throwable) {
            logger.error("Could not save where a video was", e)
        }
    }

    /** Saves where [player]'s video is; one that played to its end is forgotten instead, so it starts over. */
    private fun remember(player: AppMediaPlayer?) {
        // No player, or one that hasn't loaded a video (not played yet): nothing to save.
        val address = player?.e?.j?.toString() ?: return
        val exo = player.f
        // ExoPlayer's getPlaybackState and getCurrentPosition, by their names in Discord's build.
        val ended = exo.javaClass.getMethod("y").invoke(exo) as Int == STATE_ENDED
        val position = exo.javaClass.getMethod("T").invoke(exo) as Long
        synchronized(spots) {
            if (ended) {
                forget(address)
            } else if (position > 0) {
                spots[address] = Spot(position, SystemClock.elapsedRealtime())
            }
        }
    }

    /** Every video player in the screen [context] belongs to. */
    private fun rememberAll(context: Context) {
        val root = activityOf(context)?.window?.decorView ?: return
        val pending = ArrayList<View>()
        pending.add(root)
        while (pending.isNotEmpty()) {
            val view = pending.removeAt(pending.size - 1)
            if (view is InlineMediaView) {
                remember(view)
            } else if (view is ViewGroup) {
                var child = 0
                while (child < view.childCount) pending.add(view.getChildAt(child++))
            }
        }
    }

    private fun carryOn(viewer: WidgetMedia) {
        val address = viewer.mostRecentIntent.getParcelableExtra<MediaSource>("INTENT_MEDIA_SOURCE")?.j?.toString()
            ?: return
        val spot = take(address) ?: return
        val model = viewModelGetter.invoke(viewer) as WidgetMediaViewModel
        // Only a viewer that hasn't played yet; one coming back keeps its own position.
        if (model.currentPlayerPositionMs == 0L) model.currentPlayerPositionMs = spot.position
    }

    /** The saved spot for [address] (or the same file with other query parameters: signed links change them). */
    private fun take(address: String): Spot? = synchronized(spots) {
        val now = SystemClock.elapsedRealtime()
        spots.entries.removeAll { now - it.value.savedAt > MAX_AGE_MS }
        keyFor(address)?.let { spots.remove(it) }
    }

    private fun forget(address: String) {
        while (true) spots.remove(keyFor(address) ?: return)
    }

    private fun keyFor(address: String): String? {
        if (spots.containsKey(address)) return address
        val file = address.substringBefore('?')
        return spots.keys.firstOrNull { it.substringBefore('?') == file }
    }

    private fun activityOf(context: Context): Activity? {
        var current: Context? = context
        while (current != null) {
            if (current is Activity) return current
            current = (current as? ContextWrapper)?.baseContext
        }
        return null
    }

    private companion object {
        /** ExoPlayer's Player.STATE_ENDED. */
        const val STATE_ENDED = 4

        /** A video let go longer ago than this starts over, as it was probably watched and left. */
        const val MAX_AGE_MS = 10 * 60_000L
    }
}
