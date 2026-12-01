package com.github.yutaplug.fixes.stuckimages

import android.content.Context
import android.net.Uri
import com.aliucord.patcher.InsteadHook
import com.github.yutaplug.fixes.Fix
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import b.f.j.p.`n0$a` as FetchCallback
import b.f.j.p.y as DownloadTask

/**
 * Images (chat media, avatars, emojis, embeds) could stay empty until the app restarted. Discord's image loader
 * (Fresco) downloads on only 3 threads, with `HttpURLConnection` given a connect timeout but no read timeout: a
 * download whose connection stalls after connecting (mobile data dropping out, switching between Wi-Fi and mobile)
 * waits forever and keeps its thread. Three of them stop every image that isn't cached yet, for good.
 *
 * Each download (`b.f.j.p.y`, Fresco's `HttpUrlConnectionNetworkFetcher` task, run by its thread pool) is done here
 * the same way, with a read timeout: a stalled one fails after [READ_TIMEOUT_MS] and frees its thread, so the rest
 * keep loading, and the failed image loads again when it's shown again.
 */
internal class StuckImagesFix :
    Fix(
        "StuckImages",
        "Images stuck loading",
        "Fixes images and videos staying empty until you restart the app: a download that stalls (often on mobile " +
            "data) now gives up after 20 seconds instead of blocking every image after it.",
    ) {
    override fun start(context: Context) {
        patcher.patch(
            DownloadTask::class.java.getDeclaredMethod("run"),
            InsteadHook { call ->
                download(call.thisObject as DownloadTask)
                null
            },
        )
    }

    override fun stop(context: Context) {}

    /** What the task did, with the read timeout; the result or error goes to Fresco's callback as before. */
    private fun download(task: DownloadTask) {
        val fetcher = task.l
        val state = task.j
        val callback = task.k as FetchCallback
        var connection: HttpURLConnection? = null
        var stream: InputStream? = null
        try {
            connection = connect(state.b.e().c, fetcher.a, MAX_REDIRECTS)
            // When the response came, for Fresco's timing stats.
            state.e = fetcher.c.now()
            stream = connection.inputStream
            callback.b(stream, -1)
        } catch (e: Throwable) {
            // Fresco only reported IOExceptions; anything else left the image waiting forever.
            callback.a(e)
        } finally {
            try {
                stream?.close()
            } catch (_: IOException) {
            }
            connection?.disconnect()
        }
    }

    /**
     * Opens [uri] and waits for a 2xx answer, as Fresco does: same-scheme redirects are followed by HttpURLConnection
     * itself, a redirect to another scheme (http and https) up to [redirectsLeft] times here.
     */
    private fun connect(uri: Uri, connectTimeout: Int, redirectsLeft: Int): HttpURLConnection {
        val connection = URL(uri.toString()).openConnection() as HttpURLConnection
        connection.connectTimeout = connectTimeout
        connection.readTimeout = READ_TIMEOUT_MS
        val status = connection.responseCode
        if (status >= 200 && status < 300) return connection
        val redirect = status == 300 || status == 301 || status == 302 || status == 303 || status == 307 || status == 308
        if (!redirect) {
            connection.disconnect()
            throw IOException("Image URL $uri returned HTTP code $status")
        }
        val location = connection.getHeaderField("Location")?.let { Uri.parse(it) }
        connection.disconnect()
        if (redirectsLeft > 0 && location != null && location.scheme != uri.scheme) {
            return connect(location, connectTimeout, redirectsLeft - 1)
        }
        throw IOException(
            if (redirectsLeft == 0) "URL $uri follows too many redirects" else "URL $uri returned $status without a valid redirect",
        )
    }

    private companion object {
        /** How long a download may go without receiving anything (not its total time). */
        const val READ_TIMEOUT_MS = 20_000

        /** Fresco's own limit. */
        const val MAX_REDIRECTS = 5
    }
}
