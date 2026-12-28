package com.github.yutaplug.fixes.gifpicker

import android.content.Context
import android.net.Uri
import android.os.Looper
import android.widget.ImageView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.api.sticker.BaseSticker
import com.discord.api.sticker.StickerFormatType
import com.discord.models.gifpicker.dto.ModelGif
import com.discord.utilities.stickers.StickerUtils
import com.discord.views.sticker.StickerView
import com.discord.widgets.chat.input.gifpicker.GifAdapterItem
import com.discord.widgets.chat.input.gifpicker.GifCategoryItem
import com.discord.widgets.chat.input.gifpicker.GifCategoryViewHolder
import com.discord.widgets.chat.input.gifpicker.GifViewHolder
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixAction
import com.github.yutaplug.fixes.FixChoice
import com.github.yutaplug.fixes.frecents.GifMedia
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

    @Volatile private var lastTrim = 0L

    /** The GIF a picker tile is binding right now: its address is answered from the cache. Main thread only. */
    private var bindingGif: ModelGif? = null

    /** A web address [bindingGif]'s tile asked for that isn't cached yet: the tile waits for its download. */
    private var missed: String? = null

    /** Whether a PNG or GIF sticker is binding right now: its address is answered from the cache. Main thread only. */
    private var bindingSticker = false

    override fun start(context: Context) {
        folder = File(context.filesDir, FOLDER)
        folder.mkdirs()
        downloads = Executors.newFixedThreadPool(4) { Thread(it, "Fixes-MediaCache").apply { isDaemon = true } }
        Utils.threadPool.execute {
            moveOldCache(context)
            trim(force = true)
        }
        patchGifTiles()
        patchCategoryPreviews()
        patchStickers()
    }

    /**
     * The picker's GIFs. The tile reads its GIF's address once (`ModelGif.getGifImageUrl`, which only the tile uses)
     * while it binds: a cached GIF is given its file there, so Discord loads that instead. One that isn't cached gets the
     * placeholder after the bind (rather than an image the reused tile showed before) until its download is done.
     * The address is only swapped during the bind, so the GIF itself (sent, favorited) keeps its real address.
     */
    private fun patchGifTiles() {
        val configure = GifViewHolder.Gif::class.java.getDeclaredMethod(
            "configure",
            GifAdapterItem.GifItem::class.java,
            Integer.TYPE,
            kotlin.jvm.functions.Function1::class.java,
        )
        patcher.patch(
            configure,
            PreHook { call ->
                bindingGif = (call.args[0] as? GifAdapterItem.GifItem)?.gif
                missed = null
            },
        )
        patcher.patch(
            ModelGif::class.java.getDeclaredMethod("getGifImageUrl"),
            Hook { call ->
                if (call.thisObject !== bindingGif) return@Hook
                val url = call.result as? String ?: return@Hook
                // A favorite video without a still yet: the picker can't draw it, so it isn't worth downloading.
                if (GifMedia.needsStill(url)) return@Hook
                cachedFile(url)?.let { call.result = it } ?: run { missed = url }
            },
        )
        patcher.patch(
            configure,
            Hook { call ->
                bindingGif = null
                val url = missed ?: return@Hook
                missed = null
                val id = GifPickerImages.gifImageId
                val image = (call.thisObject as GifViewHolder.Gif).itemView.findViewById<ImageView>(id) ?: return@Hook
                waitFor(image, url)
            },
        )
    }

    /** The category previews: a handful, so a cached one is simply loaded again from its file after Discord's bind. */
    private fun patchCategoryPreviews() {
        patcher.patch(
            GifCategoryViewHolder::class.java.getDeclaredMethod(
                "configure",
                GifCategoryItem::class.java,
                kotlin.jvm.functions.Function1::class.java,
            ),
            Hook { call ->
                val url = when (val item = call.args[0]) {
                    is GifCategoryItem.Standard -> item.gifCategory.gifPreviewUrl
                    is GifCategoryItem.Trending -> item.gifPreviewUrl
                    else -> null
                } ?: return@Hook
                if (!url.startsWith("http") || GifMedia.needsStill(url)) return@Hook
                val id = GifPickerImages.previewImageId
                val image = (call.thisObject as GifCategoryViewHolder).itemView.findViewById<ImageView>(id) ?: return@Hook
                val file = cachedFile(url)
                if (file != null) GifPickerImages.show(image, file) else waitFor(image, url)
            },
        )
    }

    /**
     * PNG and GIF stickers: `StickerView.d` loads them by their address (`StickerUtils.getCDNAssetUrl`), which is
     * answered from the cache while it runs. A sticker that isn't cached shows the usual way this first time and is
     * cached for next time: GIF sticker animation sets up its animation right after Discord loads it, which a later
     * load would skip. APNG and Lottie stickers are left out: Discord downloads those itself, by the same address.
     */
    private fun patchStickers() {
        val bind = StickerView::class.java.getDeclaredMethod("d", BaseSticker::class.java, Integer::class.java)
        patcher.patch(
            bind,
            PreHook { call ->
                val format = (call.args[0] as? BaseSticker)?.a()
                bindingSticker = format != StickerFormatType.APNG && format != StickerFormatType.LOTTIE
            },
        )
        patcher.patch(bind, Hook { bindingSticker = false })
        patcher.patch(
            StickerUtils::class.java.getDeclaredMethod("getCDNAssetUrl", BaseSticker::class.java, Integer::class.java, java.lang.Boolean.TYPE),
            Hook { call ->
                if (!bindingSticker || Looper.myLooper() != Looper.getMainLooper()) return@Hook
                val url = call.result as? String ?: return@Hook
                val file = cachedFile(url)
                if (file != null) call.result = file else if (url.startsWith("http")) download(url, fileFor(url))
            },
        )
    }

    /** The cached file's address for [url], marked as used just now (for the size limit and "Keep for"), or null. */
    private fun cachedFile(url: String): String? {
        if (!url.startsWith("http")) return null
        val file = fileFor(url)
        if (!file.isFile) return null
        file.setLastModified(System.currentTimeMillis())
        return Uri.fromFile(file).toString()
    }

    /** Shows the placeholder in [image] until [url] is downloaded, then the file. */
    private fun waitFor(image: ImageView, url: String) {
        waiting[image] = url
        (image as? SimpleDraweeView)?.controller = null
        download(url, fileFor(url))
    }

    override fun stop(context: Context) {
        downloads?.shutdownNow()
        downloads = null
        loading.clear()
        bindingGif = null
        missed = null
        bindingSticker = false
        // Views still waiting get their image the normal way.
        val pending = synchronized(waiting) { HashMap(waiting).also { waiting.clear() } }
        for ((view, url) in pending) GifPickerImages.show(view, url)
    }

    /** The limits apply at once (by removing what's now over them); nothing else needs restarting. */
    override fun onChoiceChanged(choice: FixChoice) {
        Utils.threadPool.execute { trim(force = true) }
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
                if (ok) trim(force = false)
            } catch (e: Throwable) {
                logger.warn("Could not download $url: $e")
            } finally {
                loading.remove(url)
                Utils.mainThread.post { showDownloaded(url, if (ok) Uri.fromFile(file).toString() else null) }
            }
        }
    }

    /** Shows [url] in the images still waiting for it: from its [cached] file, or straight from the web if it failed. */
    private fun showDownloaded(url: String, cached: String?) {
        val views = ArrayList<ImageView>()
        synchronized(waiting) { for ((view, wanted) in waiting) if (wanted == url) views.add(view) }
        for (view in views) {
            waiting.remove(view)
            GifPickerImages.show(view, cached ?: url)
        }
    }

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
