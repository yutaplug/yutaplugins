package com.github.yutaplug.fixes.logs

import android.graphics.drawable.Animatable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.widget.ImageView
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.api.PatcherAPI
import com.aliucord.patcher.PreHook
import com.facebook.drawee.controller.ControllerListener
import com.facebook.imagepipeline.image.ImageInfo
import com.github.yutaplug.fixes.gifpicker.GifPickerImages

/**
 * Diagnostics for chat images that stay blank (reported as media "disappearing" until the app restarts): every
 * image or video preview in the chat, and every media group tile, logs a failed load with its address, the error
 * and the app's memory, and a load that's still unfinished after [SLOW_MS]. The log is shared from the Logs tab.
 */
internal object ImageLoadLog {
    /** Set on the media groups' tiles, which have no id of their own. */
    const val TILE_TAG = "fixes.mediaGroupTile"

    private const val SLOW_MS = 20_000L

    private val log = Logger("Fixes/ImageLoad")
    private val main = Handler(Looper.getMainLooper())

    private val previewId by lazy { Utils.getResId("inline_media_image_preview", "id") }

    fun patch(patcher: PatcherAPI) {
        patcher.patch(
            GifPickerImages.SET_IMAGE,
            PreHook { call ->
                try {
                    val view = call.args[0] as? ImageView ?: return@PreHook
                    // Another listener (Discord's or a fix's) stays as it is.
                    if (call.args[7] != null) return@PreHook
                    val what = kindOf(view) ?: return@PreHook
                    val urls = call.args[1] as? List<*> ?: return@PreHook
                    if (urls.isEmpty()) return@PreHook
                    call.args[7] = Watcher(what, urls.joinToString(" | "))
                } catch (e: Throwable) {
                    log.error("Couldn't watch an image", e)
                }
            },
        )
    }

    private fun kindOf(view: View): String? = when {
        view.tag == TILE_TAG -> "media group tile"
        previewId != 0 && view.id == previewId -> "chat media"
        else -> null
    }

    private fun memory(): String {
        val runtime = Runtime.getRuntime()
        val used = (runtime.totalMemory() - runtime.freeMemory()) / (1024 * 1024)
        return "memory ${used}MB of ${runtime.maxMemory() / (1024 * 1024)}MB"
    }

    /** Follows one load: what it was, when it started, and whether it ended. */
    private class Watcher(private val what: String, private val urls: String) : ControllerListener<ImageInfo> {
        @Volatile private var startedAt = 0L

        @Volatile private var done = false

        private val slowCheck = Runnable {
            if (!done) log.warn("Slow $what: not loaded after ${SLOW_MS / 1000}s, ${memory()}: $urls")
        }

        override fun onSubmit(id: String?, callerContext: Any?) {
            startedAt = SystemClock.elapsedRealtime()
            done = false
            main.removeCallbacks(slowCheck)
            main.postDelayed(slowCheck, SLOW_MS)
        }

        override fun onFinalImageSet(id: String?, info: ImageInfo?, animatable: Animatable?) {
            finish()
        }

        override fun onIntermediateImageSet(id: String?, info: ImageInfo?) {}

        override fun onIntermediateImageFailed(id: String?, throwable: Throwable?) {}

        override fun onFailure(id: String?, throwable: Throwable?) {
            finish()
            val took = if (startedAt == 0L) "?" else "${SystemClock.elapsedRealtime() - startedAt}ms"
            log.error("Failed $what after $took, ${memory()}: $urls", throwable)
        }

        /** The view was reused or left the screen before it loaded: not a failure. */
        override fun onRelease(id: String?) {
            finish()
        }

        private fun finish() {
            done = true
            main.removeCallbacks(slowCheck)
        }
    }
}
