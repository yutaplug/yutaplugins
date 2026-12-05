package com.github.yutaplug.fixes.frecents

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import com.aliucord.Logger
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Still pictures for favorite GIFs that are only a video the picker can't draw (Klipy's, saved as their mp4, since
 * Klipy has no picture under the video's name). The first frame is taken once, off the main thread, and kept as a
 * small JPEG in the app's cache, at most [MAX_FILES] of them. When one is ready, the picker is redrawn.
 */
internal object VideoStills {
    private val logger by lazy { Logger("Fixes/Frecents") }

    private const val MAX_FILES = 200
    private const val MAX_SIDE = 320
    private const val FOLDER = "fixes-gif-stills"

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

    private fun make(video: String, dir: File, file: File): Boolean {
        val retriever = MediaMetadataRetriever()
        val frame: Bitmap = try {
            retriever.setDataSource(video, HashMap())
            retriever.getFrameAtTime(0) ?: return false
        } finally {
            retriever.release()
        }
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

    /** Keeps the newest [MAX_FILES] stills. */
    private fun trim(dir: File) {
        val files = dir.listFiles() ?: return
        if (files.size <= MAX_FILES) return
        files.sortWith(Comparator { a, b -> b.lastModified().compareTo(a.lastModified()) })
        var i = MAX_FILES
        while (i < files.size) files[i++].delete()
    }
}
