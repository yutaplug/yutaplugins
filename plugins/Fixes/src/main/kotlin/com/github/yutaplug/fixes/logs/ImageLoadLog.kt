package com.github.yutaplug.fixes.logs

import android.graphics.drawable.Animatable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.api.PatcherAPI
import com.aliucord.patcher.Hook
import com.discord.api.message.embed.EmbedType
import com.discord.embed.RenderableEmbedMedia
import com.discord.widgets.chat.list.InlineMediaView
import com.facebook.drawee.controller.AbstractDraweeController
import com.facebook.drawee.controller.ControllerListener
import com.facebook.drawee.view.DraweeView
import com.facebook.imagepipeline.image.ImageInfo
import com.github.yutaplug.fixes.datasaver.PictureHeld
import java.util.WeakHashMap

/**
 * Diagnostics for chat images that stay blank (reported as media "disappearing" until the app restarts): every
 * image or video preview in the chat, and every media group tile, logs a failed load with its address, the error
 * and the app's memory, and a load that's still unfinished after [SLOW_MS]. The log is shared from the Logs tab.
 *
 * Chat previews are watched from `InlineMediaView.updateUI`, where Discord loads them (a large private method, so it
 * isn't inlined, reached from five public ones), never from `MGImages.setImage`, which every image in the app goes
 * through. Media group tiles pass a [watcher] themselves.
 */
internal object ImageLoadLog {
    private const val SLOW_MS = 20_000L

    private val log = Logger("Fixes/ImageLoad")
    private val main = Handler(Looper.getMainLooper())

    private val previewId by lazy { Utils.getResId("inline_media_image_preview", "id") }

    /** Controllers already watched: Discord can run `updateUI` without loading again. Values never refer to keys. */
    private val watched = WeakHashMap<Any, Boolean>()

    fun patch(patcher: PatcherAPI) {
        patcher.patch(
            InlineMediaView::class.java.getDeclaredMethod(
                "updateUI",
                RenderableEmbedMedia::class.java,
                String::class.java,
                EmbedType::class.java,
                Integer::class.java,
                Integer::class.java,
                String::class.java,
            ),
            Hook { call ->
                try {
                    val url = (call.args[0] as? RenderableEmbedMedia)?.a ?: return@Hook
                    if (previewId == 0) return@Hook
                    val image = (call.thisObject as View).findViewById<View>(previewId) as? DraweeView<*> ?: return@Hook
                    val controller = image.controller as? AbstractDraweeController<*, *> ?: return@Hook
                    if (watched.put(controller, true) != null) return@Hook
                    // Added after Discord's own listeners: a preview loaded while on screen has already started, so
                    // its slow check is skipped (onSubmit has passed), but a failure is still logged.
                    @Suppress("UNCHECKED_CAST")
                    (controller as AbstractDraweeController<Any?, ImageInfo>).f(Watcher("chat media", url))
                } catch (e: Throwable) {
                    log.error("Couldn't watch an image", e)
                }
            },
        )
    }

    /** A listener that logs [what] at [urls] failing or loading slowly, for loads Fixes starts itself. */
    fun watcher(what: String, urls: List<String>): ControllerListener<ImageInfo> = Watcher(what, urls.joinToString(" | "))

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
            // Not a failure: Data saver didn't let it load.
            if (throwable === PictureHeld) return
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
