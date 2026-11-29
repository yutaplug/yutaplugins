package com.github.yutaplug.fixes.gifdownload

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.aliucord.Utils
import com.aliucord.patcher.PreHook
import com.discord.api.message.embed.MessageEmbed
import com.discord.utilities.io.NetworkUtils
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemEmbed
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.discord.widgets.chat.list.entries.EmbedEntry
import com.github.yutaplug.fixes.Fix
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Collections
import java.util.Locale

/**
 * GIFs from Tenor, Giphy and Klipy are videos in Discord (gifv embeds), so downloading one saved an .mp4, or
 * nothing. Every download goes through [NetworkUtils.downloadFile] (large enough that ART never copies it into
 * its callers); for those hosts this saves a real .gif in Downloads instead:
 *  - Tenor and Giphy also host each GIF as a .gif, at an address derived from the video's,
 *  - otherwise (Klipy, or when that address doesn't work) the video is turned into a GIF ([GifWriter]).
 * The file is named after the GIF's title when its embed has one.
 */
internal class GifSaving :
    Fix(
        "GifDownloadFix",
        "GIF downloads",
        "Downloading a GIF from Tenor, Giphy or Klipy saves it as a GIF instead of a video, or failing.",
    ) {
    /** Embed titles by media address, for file names. */
    private val titles = Collections.synchronizedMap(object : LinkedHashMap<String, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 300
    })
    private val downloading: MutableSet<String> = Collections.synchronizedSet(HashSet())

    override fun start(context: Context) {
        patcher.patch(
            WidgetChatListAdapterItemEmbed::class.java,
            "onConfigure",
            arrayOf(Int::class.javaPrimitiveType!!, ChatListEntry::class.java),
            PreHook { call -> (call.args[1] as? EmbedEntry)?.embed?.let { rememberTitle(it) } },
        )
        patcher.patch(
            NetworkUtils::class.java,
            "downloadFile",
            arrayOf(Context::class.java, Uri::class.java, String::class.java, String::class.java, kotlin.jvm.functions.Function1::class.java, kotlin.jvm.functions.Function1::class.java),
            PreHook { call ->
                val uri = call.args[1] as? Uri ?: return@PreHook
                val source = unproxy(uri.toString())
                val host = hostOf(source) ?: return@PreHook
                val context = (call.args[0] as? Context)?.applicationContext ?: return@PreHook
                call.result = null
                if (!downloading.add(source)) {
                    Utils.showToast("Already downloading this GIF")
                    return@PreHook
                }
                val name = call.args[2] as String?
                val done = call.args[4]
                val failed = call.args[5]
                Utils.showToast("Downloading GIF…")
                Utils.threadPool.execute {
                    try {
                        val saved = download(context, host, source, name)
                        Utils.mainThread.post { callback(done, saved) }
                    } catch (failure: Throwable) {
                        logger.error("Could not download $source", failure)
                        Utils.mainThread.post { callback(failed, failure) }
                    } finally {
                        downloading.remove(source)
                    }
                }
            },
        )
    }

    override fun stop(context: Context) {
        patcher.unpatchAll()
        titles.clear()
    }

    private fun rememberTitle(embed: MessageEmbed) {
        val title = embed.j()?.trim()?.takeIf { it.isNotEmpty() } ?: return
        for (url in listOfNotNull(embed.m()?.c(), embed.m()?.b(), embed.h()?.c(), embed.h()?.b(), embed.l())) {
            titles[key(unproxy(url))] = title
        }
    }

    // --- Where the GIF is ---

    private fun hostOf(url: String): String? {
        val host = Uri.parse(url).host?.toLowerCase(Locale.ROOT) ?: return null
        return HOSTS.firstOrNull { host == it || host.endsWith(".$it") }
    }

    /** Discord's image proxy (`…discordapp.net/external/<hash>/https/host/path`) back to the original address. */
    private fun unproxy(url: String): String {
        val uri = Uri.parse(url)
        val segments = uri.pathSegments
        if (uri.host?.endsWith("discordapp.net") != true || segments.size < 4 || segments[0] != "external") return url
        val scheme = segments[2]
        if (scheme != "https" && scheme != "http") return url
        return scheme + "://" + segments.subList(3, segments.size).joinToString("/")
    }

    private fun key(url: String) = url.substringBefore('?')

    /** The .gif address of the same GIF, for hosts that have one. */
    private fun gifAddress(host: String, url: String): String? {
        val uri = Uri.parse(url)
        val segments = uri.pathSegments
        if (segments.isEmpty()) return null
        return when (host) {
            // media.giphy.com/media/<id>/giphy.mp4 → …/giphy.gif
            "giphy.com" -> uri.buildUpon().path(segments.dropLast(1).joinToString("/", "/") + "/giphy.gif").clearQuery().build().toString()
            // media.tenor.com/<id + 5-letter format>/<name>.mp4: AAAAC is the GIF format.
            "tenor.com" -> {
                val media = segments[0]
                if (segments.size < 2 || media.length <= 5) return null
                val name = segments.last().substringBeforeLast('.') + ".gif"
                uri.buildUpon().path("/" + media.dropLast(5) + "AAAAC/" + name).clearQuery().build().toString()
            }
            else -> null
        }
    }

    // --- Downloading ---

    private fun download(context: Context, host: String, url: String, name: String?): String {
        val temp = File.createTempFile("gif-", ".bin", context.cacheDir)
        val gif = File.createTempFile("gif-", ".gif", context.cacheDir)
        try {
            val candidates = listOfNotNull(gifAddress(host, url), url).distinct()
            var fetched = false
            for (candidate in candidates) {
                try {
                    fetch(candidate, temp)
                    fetched = true
                    break
                } catch (failure: IOException) {
                    logger.info("No GIF at $candidate: ${failure.message}")
                }
            }
            if (!fetched) throw IOException("Couldn't download the GIF")
            when (kindOf(temp)) {
                GIF -> temp.copyTo(gif, overwrite = true)
                VIDEO -> videoToGif(temp, gif)
                else -> throw IOException("The GIF's host sent something that isn't a GIF or a video")
            }
            return save(context, gif, fileName(name, url, host))
        } finally {
            temp.delete()
            gif.delete()
        }
    }

    private fun fetch(url: String, into: File) {
        val http = URL(url).openConnection() as HttpURLConnection
        try {
            http.connectTimeout = 15_000
            http.readTimeout = 30_000
            val httpStatus = http.responseCode
            if (httpStatus / 100 != 2) throw IOException("HTTP $httpStatus")
            val length = http.contentLength.toLong()
            if (length > MAX_BYTES) throw IOException("Too large")
            http.inputStream.use { input ->
                into.outputStream().use { output ->
                    val chunk = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val read = input.read(chunk)
                        if (read < 0) break
                        total += read
                        if (total > MAX_BYTES) throw IOException("Too large")
                        output.write(chunk, 0, read)
                    }
                }
            }
        } finally {
            http.disconnect()
        }
    }

    private fun kindOf(file: File): Int {
        val head = ByteArray(12)
        val read = file.inputStream().use { it.read(head) }
        if (read >= 6 && String(head, 0, 6, Charsets.US_ASCII).startsWith("GIF8")) return GIF
        if (read >= 8 && String(head, 4, 4, Charsets.US_ASCII) == "ftyp") return VIDEO
        // WebM (Matroska) starts with 1A 45 DF A3.
        if (read >= 4 && head[0] == 0x1A.toByte() && head[1] == 0x45.toByte() && head[2] == 0xDF.toByte() && head[3] == 0xA3.toByte()) {
            return VIDEO
        }
        return OTHER
    }

    /** At most [MAX_EDGE] pixels on the long side, [FPS] frames a second, [MAX_SECONDS] seconds. */
    private fun videoToGif(video: File, gif: File) {
        val decoder = MediaMetadataRetriever()
        try {
            decoder.setDataSource(video.absolutePath)
            val duration = decoder.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                ?.let { Math.min(MAX_SECONDS * 1000L, Math.max(1L, it)) } ?: throw IOException("Couldn't read the video")
            val opening = decoder.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST)
                ?: throw IOException("Couldn't read the video")
            val scale = Math.min(1f, MAX_EDGE.toFloat() / Math.max(opening.width, opening.height))
            val width = Math.max(1, Math.round(opening.width * scale))
            val height = Math.max(1, Math.round(opening.height * scale))
            opening.recycle()
            val frames = Math.max(1, (duration * FPS / 1000).toInt())
            val argb = IntArray(width * height)
            gif.outputStream().buffered().use { out ->
                val writer = GifWriter(out, width, height)
                var shown = 0L
                var i = 0
                while (i < frames) {
                    val n = i++
                    val at = n * duration / frames
                    val frame = (
                        if (Build.VERSION.SDK_INT >= 27) {
                            decoder.getScaledFrameAtTime(at * 1000, MediaMetadataRetriever.OPTION_CLOSEST, width, height)
                        } else {
                            decoder.getFrameAtTime(at * 1000, MediaMetadataRetriever.OPTION_CLOSEST)
                        }
                        ) ?: continue
                    val sized = if (frame.width == width && frame.height == height) frame else Bitmap.createScaledBitmap(frame, width, height, true)
                    sized.getPixels(argb, 0, width, 0, 0, width, height)
                    if (sized !== frame) sized.recycle()
                    frame.recycle()
                    // Delays in hundredths of a second, adding up to the video's length.
                    val until = (n + 1) * duration / frames / 10
                    writer.frame(argb, (until - shown).toInt())
                    shown = until
                }
                writer.finish()
            }
        } finally {
            decoder.release()
        }
    }

    // --- Saving ---

    private fun fileName(given: String?, url: String, host: String): String {
        val title = titles[key(url)]
        val base = listOfNotNull(given, title, Uri.parse(url).lastPathSegment)
            .map { it.substringBefore('?').substringBeforeLast('.').trim() }
            .firstOrNull { it.isNotEmpty() && !GENERIC.matcher(it).matches() }
            ?: host.substringBefore('.')
        return UNSAFE.matcher(base).replaceAll("_").take(120) + ".gif"
    }

    /** Saves to Downloads and returns the name it got. */
    private fun save(context: Context, gif: File, name: String): String {
        if (Build.VERSION.SDK_INT >= 29) {
            val files = context.contentResolver
            val fields = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "image/gif")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            }
            val uri = files.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, fields) ?: throw IOException("Couldn't save to Downloads")
            try {
                (files.openOutputStream(uri) ?: throw IOException("Couldn't save to Downloads")).use { out -> gif.inputStream().use { it.copyTo(out) } }
            } catch (failure: Throwable) {
                files.delete(uri, null, null)
                throw failure
            }
            return files.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else name
            } ?: name
        }
        @Suppress("DEPRECATION")
        val folder = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        folder.mkdirs()
        var file = File(folder, name)
        var copy = 1
        while (file.exists()) file = File(folder, name.removeSuffix(".gif") + " (" + copy++ + ").gif")
        gif.copyTo(file)
        MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), arrayOf("image/gif"), null)
        return file.name
    }

    /** Calls one of Discord's Kotlin callbacks by reflection (see CLAUDE.md). */
    private fun callback(function: Any?, value: Any) {
        if (function == null) return
        try {
            function.javaClass.getMethod("invoke", Any::class.java).invoke(function, value)
        } catch (failure: Throwable) {
            logger.error("Download callback failed", failure)
        }
    }

    private companion object {
        // What a downloaded file is (an enum would need EnumEntries, missing from Discord's Kotlin runtime).
        const val GIF = 0
        const val VIDEO = 1
        const val OTHER = 2

        val UNSAFE: java.util.regex.Pattern = java.util.regex.Pattern.compile("[\\\\/:*?\"<>|\\p{Cntrl}]")

        val HOSTS = listOf("tenor.com", "giphy.com", "klipy.com")
        const val MAX_BYTES = 64L * 1024 * 1024
        const val MAX_EDGE = 480
        const val FPS = 15
        const val MAX_SECONDS = 60

        /** Names that say nothing about the GIF: "giphy", "tenor", "AAAPo", "200w", ids… */
        val GENERIC: java.util.regex.Pattern = java.util.regex.Pattern.compile(
            "(?i)(giphy.*|tenor.*|klipy.*|[0-9]+w?(_[sd])?|[A-Za-z0-9]{16,}|image|video|gif|original)",
        )
    }
}
