package com.github.yutaplug.fixes.embedplayer

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.android.billingclient.api.ProxyBillingActivity
import com.github.yutaplug.fixes.FixPatcher
import com.github.yutaplug.fixes.ThemeUi
import java.lang.ref.WeakReference

/**
 * The full screen for [StreamPlayer]'s videos. A plugin can't have a screen of its own, so it borrows Play Billing's,
 * which isn't made again when the phone turns. The same player goes on in it, so the video doesn't start over.
 */
internal class FullscreenPlayer(
    private val logger: Logger,
    /** Whether to turn the phone's screen for a landscape video. */
    private val turns: () -> Boolean,
    private val makeStage: (Activity, StreamPlayer) -> VideoStage,
) {
    /** The video it shows, until it's closed. */
    var player: StreamPlayer? = null
        private set

    /** The screen it was opened from, whose theme the player's sheets need. */
    private var from = WeakReference<Activity>(null)
    private var screen = WeakReference<Activity>(null)

    fun open(source: Activity, player: StreamPlayer) {
        from = WeakReference(source)
        this.player = player
        try {
            source.startActivity(Intent(source, ProxyBillingActivity::class.java).putExtra(EXTRA, true))
        } catch (e: Exception) {
            logger.error("Couldn't open the full screen", e)
            Utils.showToast("Couldn't open the full screen")
        }
    }

    fun close() {
        screen.get()?.finish()
    }

    fun start(patcher: FixPatcher) {
        val create = ProxyBillingActivity::class.java.getDeclaredMethod("onCreate", Bundle::class.java)
        patcher.patch(
            create,
            PreHook { call ->
                // Without a saved state it would look for a purchase to start, and crash.
                if (isOurs(call.thisObject as Activity) && call.args[0] == null) call.args[0] = Bundle()
            },
        )
        patcher.patch(
            create,
            Hook { call ->
                val activity = call.thisObject as Activity
                if (!isOurs(activity)) return@Hook
                // Android brought it back after closing the app: there's nothing to play anymore.
                val player = player
                if (player?.playback == null) {
                    activity.finish()
                    return@Hook
                }
                try {
                    fill(activity, player)
                } catch (e: Throwable) {
                    logger.error("Couldn't show the full screen", e)
                    activity.finish()
                }
            },
        )
    }

    fun stop() {
        close()
        leave()
    }

    private fun leave() {
        val left = player
        player = null
        left?.leaveFullscreen()
    }

    private fun fill(activity: Activity, player: StreamPlayer) {
        screen = WeakReference(activity)
        // Discord's views need its theme's colors and fonts.
        from.get()?.let { ThemeUi.copyTheme(it, activity) }
        val window = activity.window
        window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        val stage = makeStage(activity, player)
        stage.setBackgroundColor(Color.BLACK)
        activity.setContentView(stage)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        val now = player.playback
        val landscape = now != null && now.width > now.height
        turn(activity, if (landscape && turns()) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_FULL_USER)
    }

    /** Called as any screen closes or goes to the background. */
    fun onLeft(activity: Activity) {
        if (activity === screen.get() && activity.isFinishing) {
            screen = WeakReference(null)
            leave()
        }
    }

    fun isOurs(activity: Activity) = activity is ProxyBillingActivity && activity.intent?.getBooleanExtra(EXTRA, false) == true

    companion object {
        private const val EXTRA = "com.github.yutaplug.fixes.EMBED_PLAYER"

        /** Android 8.0 refuses this for some screens, by throwing. */
        fun turn(activity: Activity, orientation: Int) {
            try {
                if (activity.requestedOrientation != orientation) activity.requestedOrientation = orientation
            } catch (_: IllegalStateException) {
            }
        }
    }
}
