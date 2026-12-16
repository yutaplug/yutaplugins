package com.github.yutaplug.fixes.videoawake

import android.content.Context
import android.view.View
import com.aliucord.patcher.Hook
import com.discord.player.AppMediaPlayer
import com.discord.player.MediaSource
import com.discord.player.MediaType
import com.github.yutaplug.fixes.Fix
import com.google.android.exoplayer2.ui.PlayerControlView
import com.google.android.exoplayer2.ui.PlayerView
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/**
 * 126.21 lets the screen turn off in the middle of a video. While one plays, its view asks Android to keep the screen
 * on (`keepScreenOn`). That only counts while the view is on screen, so a video that's closed, scrolled away or left
 * behind by another app never holds the screen on, whatever its player does.
 *
 * Every video goes through Discord's `AppMediaPlayer`, in the chat and in fullscreen. GIFs do too, but they loop for
 * as long as they're in view, so a chat with one would never let the screen turn off: they're left out. Sound played
 * by the audio player has a view that's never on screen.
 *
 * Both hooks run only when a video is set up, starts or stops.
 */
internal class VideoAwakeFix :
    Fix(
        "Caffeinate",
        "Keep the screen on during videos",
        "The screen no longer turns off while a video is playing, in the chat or in fullscreen. It turns off as usual " +
            "once the video is paused or over, and GIFs don't keep it on.",
    ) {
    /** Each player's view, by the listener that hears the player start and stop. Both belong to their screen. */
    private val views = WeakHashMap<Any, WeakReference<View>>()

    override fun start(context: Context) {
        patcher.patch(
            AppMediaPlayer::class.java.getDeclaredMethod(
                "a",
                MediaSource::class.java,
                Boolean::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType,
                Long::class.javaPrimitiveType,
                PlayerView::class.java,
                PlayerControlView::class.java,
            ),
            Hook { call ->
                val listener = (call.thisObject as AppMediaPlayer).g
                val view = call.args[4] as View
                if ((call.args[0] as MediaSource).l == MediaType.VIDEO) {
                    views[listener] = WeakReference(view)
                } else {
                    // The chat reuses its rows: this view may have shown a video before.
                    views.remove(listener)
                    view.keepScreenOn = false
                }
            },
        )
        // RxPlayerEventListener.onIsPlayingChanged: false when paused, loading, over, failed or let go.
        patcher.patch(
            Class.forName("b.a.p.k").getDeclaredMethod("j0", Boolean::class.javaPrimitiveType),
            Hook { call -> views[call.thisObject]?.get()?.keepScreenOn = call.args[0] as Boolean },
        )
    }

    override fun stop(context: Context) {
        for (view in ArrayList(views.values)) view.get()?.keepScreenOn = false
        views.clear()
    }
}
