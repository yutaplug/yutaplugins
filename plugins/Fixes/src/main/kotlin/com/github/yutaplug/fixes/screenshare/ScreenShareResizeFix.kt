package com.github.yutaplug.fixes.screenshare

import android.content.Context
import android.hardware.display.VirtualDisplay
import android.os.Build
import com.aliucord.patcher.PreHook
import com.github.yutaplug.fixes.Fix
import org.webrtc.ScreenCapturerAndroid
import org.webrtc.SurfaceTextureHelper

/**
 * While you share your screen, Discord's screen capturer (`b.a.q.m0.b`) checks the screen's size on every frame, and
 * when it changed (the status or navigation bar showing or hiding as you move between screens, or turning the phone),
 * WebRTC's `ScreenCapturerAndroid.changeCaptureFormat` throws away the capture's virtual display and makes a new one.
 * Android 14 made screen capture ask for every new virtual display of an app built for older Android, as 126.21 is, so
 * "Share your screen with Aliucord?" came back over and over during a stream.
 *
 * This resizes the virtual display in place instead, as newer WebRTC does: the capture keeps going at the new size
 * without asking again.
 */
internal class ScreenShareResizeFix :
    Fix(
        "screenShareResize",
        "Screen sharing prompt",
        "Sharing your screen no longer asks \"Share your screen with Aliucord?\" again and again while you move " +
            "around the app or turn your phone (Android 14 and newer).",
    ) {
    override fun start(context: Context) {
        // Android 13 and older never ask again, and keep Discord's own way.
        if (Build.VERSION.SDK_INT < 34) return
        val capturer = ScreenCapturerAndroid::class.java
        val display = capturer.getDeclaredField("virtualDisplay").apply { isAccessible = true }
        val helper = capturer.getDeclaredField("surfaceTextureHelper").apply { isAccessible = true }
        val width = capturer.getDeclaredField("width").apply { isAccessible = true }
        val height = capturer.getDeclaredField("height").apply { isAccessible = true }
        // The runnable changeCaptureFormat posts to the capture thread: release the display, then create another.
        val recreate = Class.forName("org.webrtc.ScreenCapturerAndroid\$2")
        val owner = recreate.getDeclaredField("this\$0").apply { isAccessible = true }
        patcher.patch(
            recreate.getDeclaredMethod("run"),
            PreHook { call ->
                try {
                    val screen = owner.get(call.thisObject) as? ScreenCapturerAndroid ?: return@PreHook
                    val virtual = display.get(screen) as? VirtualDisplay ?: return@PreHook
                    val textures = helper.get(screen) as? SurfaceTextureHelper ?: return@PreHook
                    val w = width.getInt(screen)
                    val h = height.getInt(screen)
                    if (w <= 0 || h <= 0) return@PreHook
                    // The capture surface takes frames of the new size, and the same display draws into it.
                    textures.setTextureSize(w, h)
                    virtual.resize(w, h, DISPLAY_DPI)
                    call.result = null
                } catch (e: Throwable) {
                    logger.error("Couldn't resize the screen share", e)
                }
            },
        )
    }

    override fun stop(context: Context) {}

    private companion object {
        /** WebRTC's `VIRTUAL_DISPLAY_DPI`, which the display was made with. */
        const val DISPLAY_DPI = 400
    }
}
