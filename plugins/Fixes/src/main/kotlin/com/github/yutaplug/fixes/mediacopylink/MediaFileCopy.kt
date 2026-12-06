package com.github.yutaplug.fixes.mediacopylink

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.FileProvider
import com.aliucord.Http
import com.aliucord.Logger
import com.aliucord.Utils
import java.io.File
import java.io.FileOutputStream

/**
 * Puts a picture or video itself on the clipboard, not its link, so it can be pasted into apps that take images. The
 * file is downloaded to Fixes' own folder in the app's files (one file at a time: each copy replaces the last) and
 * handed out through Discord's own file provider, which covers that folder, as a content link the clipboard grants to
 * the app that pastes it.
 */
internal object MediaFileCopy {
    private val logger = Logger("Fixes/CopyMedia")
    private val main = Handler(Looper.getMainLooper())

    /** The copy that's downloading, so asking again doesn't start another. */
    @Volatile private var busy = false

    fun copy(context: Context, link: String) {
        if (busy) return
        busy = true
        Utils.showToast("Copying…")
        Utils.threadPool.execute {
            val result = try {
                download(context, link)
            } catch (e: Throwable) {
                logger.warn("Couldn't copy media from $link: $e")
                null
            }
            main.post {
                busy = false
                if (result == null) {
                    Utils.showToast("Couldn't copy this media")
                    return@post
                }
                try {
                    val uri = FileProvider.getUriForFile(context, context.packageName + ".file-provider", result)
                    val clip = ClipData.newUri(context.contentResolver, result.name, uri)
                    (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(clip)
                    // Android 13 and later show their own message when something is copied.
                    if (Build.VERSION.SDK_INT < 33) Utils.showToast("Copied to clipboard")
                } catch (e: Throwable) {
                    logger.error("Couldn't put the media on the clipboard", e)
                    Utils.showToast("Couldn't copy this media")
                }
            }
        }
    }

    /** Downloads [link] into Fixes' clipboard folder, after emptying it, and names it after the link's file. */
    private fun download(context: Context, link: String): File? {
        val folder = File(context.filesDir, FOLDER)
        if (!folder.isDirectory && !folder.mkdirs()) return null
        folder.listFiles()?.forEach { it.delete() }
        Http.Request(link, "GET").use { request ->
            request.setRequestTimeout(30_000)
            val response = request.execute()
            if (response.statusCode / 100 != 2) throw IllegalStateException("answered ${response.statusCode}")
            val type = request.conn.contentType.orEmpty().substringBefore(';').trim().lowercase()
            val target = File(folder, fileName(link, type))
            request.conn.inputStream.use { input ->
                FileOutputStream(target).use { output -> input.copyTo(output) }
            }
            return if (target.length() > 0) target else null
        }
    }

    /**
     * The link's own file name, letters, digits and `._-` only, with an extension that matches what the server sent
     * (the media proxy can answer a .png link with a webp, for example), so the app that pastes it reads it right.
     */
    private fun fileName(link: String, type: String): String {
        val path = link.substringBefore('?').substringBefore('#').substringAfterLast('/')
        val clean = StringBuilder()
        for (c in path) clean.append(if (c.isLetterOrDigit() || c == '.' || c == '_' || c == '-') c else '_')
        var base = clean.toString().substringBeforeLast('.')
        if (base.isEmpty()) base = "media"
        val known = when (type) {
            "image/png" -> "png"
            "image/jpeg" -> "jpg"
            "image/gif" -> "gif"
            "image/webp" -> "webp"
            "video/mp4" -> "mp4"
            "video/webm" -> "webm"
            "video/quicktime" -> "mov"
            else -> null
        }
        val ext = known ?: clean.toString().substringAfterLast('.', "").let { if (it.isNotEmpty()) it else "bin" }
        return "$base.$ext"
    }

    /** Under the app's files, which Discord's file provider shares as `files`. */
    private const val FOLDER = "fixes-clipboard"
}
