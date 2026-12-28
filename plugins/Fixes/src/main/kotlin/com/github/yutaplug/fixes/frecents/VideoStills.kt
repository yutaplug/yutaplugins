package com.github.yutaplug.fixes.frecents

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.os.Build
import com.aliucord.Logger
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Still pictures for favorite GIFs the picker can't draw: a video (Klipy's, saved as their mp4, since Klipy has no
 * picture under the video's name) or an AVIF picture (fixvx/vxtwitter's GIFs), which 126.21's Fresco can't decode.
 * The first frame is taken once, off the main thread, and kept as a small JPEG in the app's cache, at most
 * [MAX_FILES] of them. When one is ready, the picker is redrawn.
 */
internal object VideoStills {
    private val logger by lazy { Logger("Fixes/Frecents") }

    /** About 20 KB each. More favorite videos than this are read again on each start, so it's a lot. */
    private const val MAX_FILES = 1000
    private const val MAX_SIDE = 320
    private const val FOLDER = "fixes-gif-stills"
    private const val MAX_DOWNLOAD = 20 * 1024 * 1024

    @Volatile private var folder: File? = null

    /** Stills found or made this session, by video (as many as there are video favorites; cleared in [stop]). */
    private val known = HashMap<String, String>()

    /** Videos being read now, so each is read once. */
    private val pending = HashSet<String>()

    /** Videos that couldn't be read this session, not tried again until the next start. */
    private val failed = HashSet<String>()

    private var worker: ExecutorService? = null

    fun start(context: Context) {
        folder = File(context.cacheDir, FOLDER)
    }

    fun stop() {
        synchronized(this) {
            worker?.shutdownNow()
            worker = null
            pending.clear()
            failed.clear()
            known.clear()
        }
    }

    /**
     * The still for [video] as a file URI, or null while it isn't made yet (it's started, and [ready] runs once it's
     * there) or couldn't be made.
     */
    fun stillOf(video: String, ready: () -> Unit): String? {
        // Known by the link without its query: a refreshed attachment link is the same video. Failures are kept by
        // the whole link, so a refreshed one is tried again.
        val key = video.substringBefore('?')
        synchronized(this) { known[key]?.let { return it } }
        val dir = folder ?: return null
        val file = File(dir, Integer.toHexString(key.hashCode()) + "-" + key.length + ".jpg")
        if (file.exists()) {
            val uri = "file://" + file.absolutePath
            synchronized(this) { known[key] = uri }
            return uri
        }
        synchronized(this) {
            if (video in failed || !pending.add(video)) return null
            val pool = worker ?: Executors.newSingleThreadExecutor().also { worker = it }
            pool.execute {
                val made = try {
                    make(video, dir, file)
                } catch (e: Throwable) {
                    logger.warn("Couldn't make a picture for a favorite GIF ($video): $e")
                    false
                }
                synchronized(this) {
                    pending.remove(video)
                    if (!made) failed.add(video)
                }
                if (made) ready()
            }
        }
        return null
    }

    /** Whether [video] couldn't be read this session. */
    fun hasFailed(video: String): Boolean = synchronized(this) { video in failed }

    private fun make(media: String, dir: File, file: File): Boolean {
        val frame = (if (isAvif(media)) avifFrame(media) else videoFrame(media)) ?: return false
        val scale = Math.min(1f, MAX_SIDE.toFloat() / Math.max(frame.width, frame.height))
        val small = if (scale < 1f) {
            Bitmap.createScaledBitmap(frame, Math.max(1, (frame.width * scale).toInt()), Math.max(1, (frame.height * scale).toInt()), true)
        } else {
            frame
        }
        dir.mkdirs()
        val part = File(dir, file.name + ".part")
        FileOutputStream(part).use { small.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        if (small !== frame) small.recycle()
        frame.recycle()
        if (!part.renameTo(file)) return false
        trim(dir)
        return true
    }

    private fun videoFrame(video: String): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(video, HashMap())
            retriever.getFrameAtTime(0)
        } finally {
            retriever.release()
        }
    }

    private fun isAvif(url: String): Boolean =
        url.substringBefore('?').substringBefore('#').lowercase(Locale.ROOT).endsWith(".avif")

    /**
     * An AVIF picture's first frame, shrunk to [MAX_SIDE], through Android's own decoder, which reads AVIF from
     * Android 12 on. Android's video reader refuses AVIF, and before Android 12 nothing in the app can decode it.
     */
    private fun avifFrame(url: String): Bitmap? {
        if (Build.VERSION.SDK_INT < 31) throw UnsupportedOperationException("AVIF pictures need Android 12 or later")
        val bytes = download(url)
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
            val side = Math.max(info.size.width, info.size.height)
            if (side > MAX_SIDE) {
                val scale = MAX_SIDE.toFloat() / side
                decoder.setTargetSize(
                    Math.max(1, (info.size.width * scale).toInt()),
                    Math.max(1, (info.size.height * scale).toInt()),
                )
            }
            // Software, so it can be compressed to JPEG.
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    }

    /** The file at [url], at most [MAX_DOWNLOAD] bytes. */
    private fun download(url: String): ByteArray {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            val status = connection.responseCode
            if (status / 100 != 2) throw IOException("HTTP $status")
            val out = ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                    if (out.size() > MAX_DOWNLOAD) throw IOException("larger than ${MAX_DOWNLOAD / (1024 * 1024)} MB")
                }
            }
            return out.toByteArray()
        } finally {
            connection.disconnect()
        }
    }

    /** Keeps the newest [MAX_FILES] stills. */
    private fun trim(dir: File) {
        val files = dir.listFiles() ?: return
        if (files.size <= MAX_FILES) return
        files.sortWith(Comparator { a, b -> b.lastModified().compareTo(a.lastModified()) })
        var i = MAX_FILES
        while (i < files.size) files[i++].delete()
    }
}
