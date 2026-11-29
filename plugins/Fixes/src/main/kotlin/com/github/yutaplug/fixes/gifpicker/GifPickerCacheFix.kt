package com.github.yutaplug.fixes.gifpicker

import android.content.Context
import android.net.Uri
import android.widget.ImageView
import com.aliucord.Utils
import com.aliucord.patcher.PreHook
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.Fix
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Discord's image disk cache is 40MB shared by every image in the app (chat images, avatars, emojis), so the GIF
 * picker's GIFs were soon pushed out and downloaded again each time, which made picking one slow. The picker's GIFs
 * get their own cache instead: each is downloaded once into the app's cache folder (up to [MAX_BYTES], oldest
 * used removed first) and shown from there.
 */
internal class GifPickerCacheFix :
    Fix(
        "GifPickerCache",
        "GIF picker cache",
        "Keeps the GIFs you see in the GIF picker on your phone, so they show right away next time instead of " +
            "downloading again. Uses up to 100MB of the app's cache.",
    ) {
    private lateinit var folder: File
    private var downloads: ExecutorService? = null

    /** URLs being downloaded. */
    private val loading: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Which URL each picker image is waiting for (views are reused while scrolling). */
    private val waiting = Collections.synchronizedMap(WeakHashMap<ImageView, String>())

    override fun start(context: Context) {
        folder = File(context.cacheDir, "fixes_gif_picker")
        folder.mkdirs()
        downloads = Executors.newFixedThreadPool(4) { Thread(it, "Fixes-GifCache").apply { isDaemon = true } }
        patcher.patch(
            GifPickerImages.SET_IMAGE,
            PreHook { call ->
                if (skipOnce) return@PreHook
                val view = call.args[0] as? ImageView ?: return@PreHook
                if (!GifPickerImages.isPickerGif(view)) return@PreHook
                val url = (call.args[1] as? List<*>)?.singleOrNull() as? String ?: return@PreHook
                if (!url.startsWith("http")) return@PreHook
                val file = fileFor(url)
                if (file.isFile) {
                    waiting.remove(view)
                    file.setLastModified(System.currentTimeMillis())
                    call.args[1] = listOf(Uri.fromFile(file).toString())
                    return@PreHook
                }
                // Shown once it's downloaded; until then the picker's placeholder, not a GIF the view showed before.
                waiting[view] = url
                (view as? SimpleDraweeView)?.controller = null
                download(url, file)
                call.result = null
            },
        )
    }

    override fun stop(context: Context) {
        downloads?.shutdownNow()
        downloads = null
        loading.clear()
        // Views still waiting get their GIF the normal way.
        val pending = synchronized(waiting) { HashMap(waiting).also { waiting.clear() } }
        for ((view, url) in pending) GifPickerImages.show(view, url)
    }

    private fun download(url: String, file: File) {
        val executor = downloads ?: return
        if (!loading.add(url)) return
        executor.execute {
            var ok = false
            try {
                val temp = File(folder, file.name + ".part")
                val connection = URL(url).openConnection() as HttpURLConnection
                connection.connectTimeout = 15_000
                connection.readTimeout = 30_000
                try {
                    if (connection.responseCode / 100 != 2) throw IllegalStateException("HTTP ${connection.responseCode}")
                    connection.inputStream.use { input -> temp.outputStream().use { input.copyTo(it) } }
                } finally {
                    connection.disconnect()
                }
                ok = temp.renameTo(file)
                if (ok) trim()
            } catch (e: Throwable) {
                logger.warn("Could not download $url: $e")
            } finally {
                loading.remove(url)
                Utils.mainThread.post { showDownloaded(url, ok) }
            }
        }
    }

    /** Shows [url] in the picker images still waiting for it: from the cache, or straight from the web if it failed. */
    private fun showDownloaded(url: String, cached: Boolean) {
        val views = synchronized(waiting) { waiting.filterValues { it == url }.keys.toList() }
        for (view in views) {
            if (cached) {
                GifPickerImages.show(view, url) // through the hook above, now from the cache
            } else {
                waiting.remove(view)
                // Skip this fix once: Discord loads it as usual.
                skipOnce = true
                try {
                    GifPickerImages.show(view, url)
                } finally {
                    skipOnce = false
                }
            }
        }
    }

    @Volatile private var skipOnce = false

    /** Removes the least recently used GIFs while the cache is over [MAX_BYTES]. */
    private fun trim() {
        val files = folder.listFiles { f -> f.isFile && !f.name.endsWith(".part") } ?: return
        var total = 0L
        for (f in files) total += f.length()
        if (total <= MAX_BYTES) return
        files.sortBy { it.lastModified() }
        var i = 0
        while (total > MAX_BYTES && i < files.size) {
            val f = files[i++]
            val size = f.length()
            if (f.delete()) total -= size
        }
    }

    private fun fileFor(url: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest(url.toByteArray())
        val name = StringBuilder()
        var i = 0
        while (i < 16) name.append(String.format("%02x", digest[i++]))
        return File(folder, "$name.gif")
    }

    private companion object {
        const val MAX_BYTES = 100L * 1024 * 1024
    }
}
