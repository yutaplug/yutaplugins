package com.github.yutaplug.fixes.gifpicker

import android.content.Context
import android.net.Uri
import android.widget.ImageView
import com.aliucord.Utils
import com.aliucord.patcher.PreHook
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixAction
import com.github.yutaplug.fixes.FixChoice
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
 * Discord's image disk cache is 40MB shared by every image in the app (chat images, avatars, emojis), so GIFs and
 * stickers were soon pushed out and downloaded again each time. The GIF picker's GIFs and stickers (PNG and GIF ones,
 * in chat and the picker; Discord keeps animated APNG/Lottie stickers itself) get their own cache instead: each is
 * downloaded once into the app's files folder and shown from there.
 *
 * It's kept in the app's files, not its cache folder, which Android empties by itself when storage runs low (GIFs
 * seemed to be forgotten at random). Its size and how long unused files are kept are options; the least recently
 * used go first.
 */
internal class GifPickerCacheFix :
    Fix(
        "GifPickerCache",
        "GIF and sticker cache",
        "Keeps the GIFs you see in the GIF picker and stickers on your phone, so they show right away next time " +
            "instead of downloading again. Its size and how long it keeps them can be changed in its options.",
    ) {
    private val sizeChoice = FixChoice(
        "mediaCacheMaxMb",
        "Cache size",
        "The most space the cache uses. The GIFs and stickers you haven't seen for longest are removed first.",
        listOf("100 MB" to "100", "250 MB" to "250", "500 MB" to "500", "1 GB" to "1024", "2 GB" to "2048", "Unlimited" to "0"),
        "250",
    )
    private val ageChoice = FixChoice(
        "mediaCacheMaxDays",
        "Keep for",
        "How long a GIF or sticker stays cached after you last saw it.",
        listOf("Forever" to "0", "1 day" to "1", "1 week" to "7", "1 month" to "30", "3 months" to "90"),
        "0",
    )

    override val fixChoices get() = listOf(sizeChoice, ageChoice)

    override val fixActions
        get() = listOf(
            FixAction("Clear cache", "Deletes every cached GIF and sticker. They download again when you see them.") { context ->
                Utils.threadPool.execute {
                    val folder = File(context.filesDir, FOLDER)
                    var freed = 0L
                    folder.listFiles()?.forEach { file ->
                        val size = file.length()
                        if (file.delete()) freed += size
                    }
                    Utils.mainThread.post { Utils.showToast("Cleared ${freed / (1024 * 1024)} MB of GIFs and stickers") }
                }
            },
        )

    private lateinit var folder: File
    private var downloads: ExecutorService? = null

    /** URLs being downloaded. */
    private val loading: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Which URL each image is waiting for (views are reused while scrolling). */
    private val waiting = Collections.synchronizedMap(WeakHashMap<ImageView, String>())

    private val stickerImageId by lazy { Utils.getResId("sticker_view_imageview", "id") }

    @Volatile private var lastTrim = 0L

    override fun start(context: Context) {
        folder = File(context.filesDir, FOLDER)
        folder.mkdirs()
        downloads = Executors.newFixedThreadPool(4) { Thread(it, "Fixes-MediaCache").apply { isDaemon = true } }
        Utils.threadPool.execute {
            moveOldCache(context)
            trim(force = true)
        }
        patcher.patch(
            GifPickerImages.SET_IMAGE,
            PreHook { call ->
                if (skipOnce) return@PreHook
                val view = call.args[0] as? ImageView ?: return@PreHook
                if (!GifPickerImages.isPickerGif(view) && !isSticker(view)) return@PreHook
                val url = (call.args[1] as? List<*>)?.singleOrNull() as? String ?: return@PreHook
                if (!url.startsWith("http")) return@PreHook
                val file = fileFor(url)
                if (file.isFile) {
                    waiting.remove(view)
                    // Marks it as used just now, for the size limit and "Keep for".
                    file.setLastModified(System.currentTimeMillis())
                    call.args[1] = listOf(Uri.fromFile(file).toString())
                    return@PreHook
                }
                // A sticker shows the usual way this first time, and is cached for next time: the GIF sticker
                // animation fix sets up its animation right after Discord loads it, which a later load would skip.
                if (isSticker(view)) {
                    download(url, file)
                    return@PreHook
                }
                // Shown once it's downloaded; until then the placeholder, not an image the view showed before.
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
        // Views still waiting get their image the normal way.
        val pending = synchronized(waiting) { HashMap(waiting).also { waiting.clear() } }
        for ((view, url) in pending) GifPickerImages.show(view, url)
    }

    /** The limits apply at once (by removing what's now over them); nothing else needs restarting. */
    override fun onChoiceChanged(choice: FixChoice) {
        Utils.threadPool.execute { trim(force = true) }
    }

    private fun isSticker(view: ImageView) = stickerImageId != 0 && view.id == stickerImageId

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
                if (ok) trim(force = false)
            } catch (e: Throwable) {
                logger.warn("Could not download $url: $e")
            } finally {
                loading.remove(url)
                Utils.mainThread.post { showDownloaded(url, ok) }
            }
        }
    }

    /** Shows [url] in the images still waiting for it: from the cache, or straight from the web if it failed. */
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

    /**
     * Removes what's older than "Keep for" and, while over "Cache size", the least recently used. After a download
     * it runs at most once a minute (listing a big cache isn't free); [force] runs it now.
     */
    @Synchronized
    private fun trim(force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - lastTrim < 60_000L) return
        lastTrim = now
        val files = folder.listFiles { f -> f.isFile && !f.name.endsWith(".part") } ?: return
        val days = choiceOf(ageChoice).toLongOrNull() ?: 0L
        val maxBytes = (choiceOf(sizeChoice).toLongOrNull() ?: 0L) * 1024 * 1024
        val kept = ArrayList<File>(files.size)
        var total = 0L
        for (f in files) {
            if (days > 0 && now - f.lastModified() > days * DAY_MS) {
                f.delete()
            } else {
                kept.add(f)
                total += f.length()
            }
        }
        if (maxBytes <= 0 || total <= maxBytes) return
        kept.sortBy { it.lastModified() }
        var i = 0
        while (total > maxBytes && i < kept.size) {
            val f = kept[i++]
            val size = f.length()
            if (f.delete()) total -= size
        }
    }

    /** GIFs cached before, in the app's cache folder, move to the new one instead of downloading again. */
    private fun moveOldCache(context: Context) {
        val old = File(context.cacheDir, OLD_FOLDER)
        val files = old.listFiles() ?: return
        for (f in files) if (!f.name.endsWith(".part")) f.renameTo(File(folder, f.name))
        old.deleteRecursively()
    }

    /**
     * The file for [url]: a hash of it, without the expiry signature Discord's CDN adds to some links (`ex`, `is`,
     * `hm`), which changes over time and would otherwise make the same GIF look new.
     */
    private fun fileFor(url: String): File {
        val key = try {
            val uri = Uri.parse(url)
            if (uri.getQueryParameter("ex") == null) {
                url
            } else {
                val builder = uri.buildUpon().clearQuery()
                for (name in uri.queryParameterNames) {
                    if (name == "ex" || name == "is" || name == "hm") continue
                    for (value in uri.getQueryParameters(name)) builder.appendQueryParameter(name, value)
                }
                builder.build().toString()
            }
        } catch (_: Throwable) {
            url
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray())
        val name = StringBuilder()
        var i = 0
        while (i < 16) name.append(String.format("%02x", digest[i++]))
        // The old cache's names, so its GIFs are found after moving.
        return File(folder, "$name.gif")
    }

    private companion object {
        const val FOLDER = "fixes_media_cache"
        const val OLD_FOLDER = "fixes_gif_picker"
        const val DAY_MS = 24L * 60 * 60 * 1000
    }
}
