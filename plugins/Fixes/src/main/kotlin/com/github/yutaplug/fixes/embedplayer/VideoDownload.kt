package com.github.yutaplug.fixes.embedplayer

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.aliucord.Logger
import com.aliucord.Utils
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.util.Collections
import java.util.regex.Pattern

/**
 * Saves a video or its sound to Downloads. YouTube's better qualities come as two files, which Android puts together
 * into one without changing them.
 */
internal object VideoDownload {
    private val logger = Logger("Fixes/PlayEmbeds")

    /** Before Android 7, its muxer breaks H.264 video with B-frames, which YouTube's has. */
    val canJoin: Boolean get() = Build.VERSION.SDK_INT >= 24

    /** What's being saved now, so that a second tap doesn't save it twice. */
    private val running: MutableSet<String> = Collections.synchronizedSet(HashSet())

    /** Saves [version], or only the sound when it's null. */
    fun start(app: Context, stream: PlayableStream, version: Version?, title: String) {
        val source = version?.url ?: stream.audio ?: return
        if (!running.add(source)) {
            Utils.showToast("Already downloading it")
            return
        }
        Utils.showToast("Downloading...")
        Utils.threadPool.execute {
            val folder = File(app.cacheDir, "fixes-video-${System.nanoTime()}")
            try {
                folder.mkdirs()
                val first = File(folder, "first")
                fetch(source, first, stream)
                val name = nameOf(title, version)
                val finished = if (version == null || version.silent) {
                    val second = if (version == null) null else File(folder, "second").also { fetch(stream.audio!!, it, stream) }
                    File(folder, "joined").also { join(listOfNotNull(first, second), it) }
                } else {
                    first
                }
                val saved = save(app, finished, name, if (version == null) "audio/mp4" else "video/mp4")
                Utils.showToast("Saved to Downloads/$saved", true)
            } catch (e: CantPlay) {
                Utils.showToast(e.message!!, true)
            } catch (e: Exception) {
                logger.error("Couldn't download a video", e)
                Utils.showToast("Couldn't download it")
            } finally {
                folder.deleteRecursively()
                running.remove(source)
            }
        }
    }

    private fun nameOf(title: String, version: Version?): String {
        val plain = UNSAFE.matcher(title).replaceAll("_").trim().take(100).ifEmpty { "video" }
        return if (version == null) "$plain.m4a" else "$plain (${version.label}).mp4"
    }

    /** A piece at a time when the site is slow with whole files ([PieceSource]). */
    private fun fetch(url: String, to: File, stream: PlayableStream) {
        to.outputStream().buffered().use { out ->
            if (!stream.inPieces) {
                fetchPart(url, null, out, stream)
                return
            }
            val size = Uri.parse(url).getQueryParameter("clen")?.toLongOrNull()
            var at = 0L
            while (size == null || at < size) {
                val last = if (size == null) at + PieceSource.SIZE - 1 else Math.min(size, at + PieceSource.SIZE) - 1
                val count = fetchPart(url, "bytes=$at-$last", out, stream)
                at += count
                if (count < PieceSource.SIZE) break
            }
            if (size != null && at < size) throw IOException("Only got $at of $size bytes")
        }
    }

    private fun fetchPart(url: String, range: String?, out: OutputStream, stream: PlayableStream): Long {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.setRequestProperty("User-Agent", WebPage.BROWSER)
            for ((name, value) in stream.headers) connection.setRequestProperty(name, value)
            if (range != null) connection.setRequestProperty("Range", range)
            val status = connection.responseCode
            // Right at the end of a file whose size isn't known.
            if (range != null && status == 416) return 0L
            // For some of its apps' links, YouTube refuses what comes after about the first minute.
            if (range != null && status == 403) throw CantPlay("YouTube doesn't let other apps download all of this video")
            if (status != (if (range == null) 200 else 206)) throw IOException("The site answered $status")
            val count = connection.inputStream.use { it.copyTo(out, 64 * 1024) }
            val expected = connection.getHeaderField("Content-Length")?.toLongOrNull()
            if (expected != null && count < expected) throw IOException("The connection was cut")
            return count
        } finally {
            connection.disconnect()
        }
    }

    /** Puts the tracks of [from] into one file as they are, in the order they're played. */
    @SuppressLint("WrongConstant")
    private fun join(from: List<File>, to: File) {
        val parts = ArrayList<MediaExtractor>()
        var muxer: MediaMuxer? = null
        try {
            val writer = MediaMuxer(to.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = writer
            val tracks = ArrayList<Int>()
            var room = 1024 * 1024
            for (file in from) {
                val part = MediaExtractor()
                parts.add(part)
                part.setDataSource(file.path)
                if (part.trackCount == 0) throw IOException("The file has nothing in it")
                part.selectTrack(0)
                val format = part.getTrackFormat(0)
                if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) room = Math.max(room, format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
                tracks.add(writer.addTrack(format))
            }
            writer.start()
            val buffer = ByteBuffer.allocateDirect(room)
            val info = MediaCodec.BufferInfo()
            while (true) {
                var next = -1
                for ((index, part) in parts.withIndex()) {
                    if (part.sampleTime < 0) continue
                    if (next < 0 || part.sampleTime < parts[next].sampleTime) next = index
                }
                if (next < 0) break
                val part = parts[next]
                val size = part.readSampleData(buffer, 0)
                if (size < 0) break
                info.set(0, size, part.sampleTime, part.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC)
                writer.writeSampleData(tracks[next], buffer, info)
                part.advance()
            }
            writer.stop()
        } finally {
            for (part in parts) part.release()
            try {
                muxer?.release()
            } catch (_: Exception) {
            }
        }
    }

    /** Copies [file] to Downloads and returns the name it got there. */
    private fun save(context: Context, file: File, name: String, type: String): String {
        if (Build.VERSION.SDK_INT >= 29) {
            val files = context.contentResolver
            val fields = ContentValues()
            fields.put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            fields.put(MediaStore.MediaColumns.MIME_TYPE, type)
            fields.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            val place = files.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, fields) ?: throw IOException("Couldn't write to Downloads")
            try {
                (files.openOutputStream(place) ?: throw IOException("Couldn't write to Downloads")).use { out -> file.inputStream().use { it.copyTo(out) } }
            } catch (e: Exception) {
                files.delete(place, null, null)
                throw e
            }
            return name
        }
        @Suppress("DEPRECATION")
        val folder = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        folder.mkdirs()
        var target = File(folder, name)
        var number = 1
        while (target.exists()) target = File(folder, "${name.substringBeforeLast('.')} (${number++}).${name.substringAfterLast('.')}")
        try {
            file.copyTo(target)
        } catch (e: Exception) {
            target.delete()
            throw e
        }
        MediaScannerConnection.scanFile(context, arrayOf(target.path), arrayOf(type), null)
        return target.name
    }

    private val UNSAFE = Pattern.compile("[\\\\/:*?\"<>|\\p{Cntrl}]")
}
