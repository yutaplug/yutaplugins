package com.github.yutaplug.fixes.frecents

import com.aliucord.Http
import com.aliucord.Logger
import com.aliucord.utils.IOUtils
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Fresh links for favorites that are Discord attachments. Attachment links are signed and expire (their `ex`, `is`
 * and `hm` parameters), so a favorite saved with one stops loading after a while. Expired ones are sent to Discord's
 * `POST /attachments/refresh-urls` (up to [BATCH] per call) off the main thread, and the fresh links are kept for the
 * session (at most as many as there are favorites; cleared in [stop]); then the picker is redrawn.
 */
internal object AttachmentLinks {
    private val logger by lazy { Logger("Fixes/Frecents") }

    private const val BATCH = 50

    /** Refreshed links ahead of this are refreshed again, as they'd expire while the picker is open. */
    private const val MARGIN_SECONDS = 60 * 60L

    private val fresh = HashMap<String, String>()
    private val asked = HashSet<String>()
    private var worker: ExecutorService? = null

    fun stop() {
        synchronized(this) {
            worker?.shutdownNow()
            worker = null
            fresh.clear()
            asked.clear()
        }
    }

    /** Whether [link] is a file uploaded to Discord, on its CDN or its media proxy. */
    fun isAttachment(link: String): Boolean =
        link.startsWith("https://cdn.discordapp.com/attachments/") || link.startsWith("https://media.discordapp.net/attachments/")

    /**
     * [link], or its refreshed version when it's an attachment link that has expired and been refreshed. An expired
     * one is queued to refresh; [ready] runs when fresh links came.
     */
    fun current(link: String, ready: () -> Unit): String {
        if (!isAttachment(link)) return link
        synchronized(this) {
            fresh[link]?.let { return it }
            if (!expired(link) || !asked.add(link)) return link
        }
        queue(ready)
        return link
    }

    /**
     * [link] fresh, for sending it: an expired attachment link is refreshed right away. Blocks, so it's called off the
     * main thread; gives back [link] itself when it can't be refreshed.
     */
    fun freshNow(link: String): String {
        if (!isAttachment(link)) return link
        synchronized(this) {
            fresh[link]?.let { return it }
            if (!expired(link)) return link
        }
        return try {
            val refreshed = refresh(listOf(link))
            synchronized(this) { fresh.putAll(refreshed) }
            refreshed[link] ?: link
        } catch (e: Throwable) {
            logger.warn("Couldn't refresh a favorite attachment link: ${e.message}")
            link
        }
    }

    /**
     * Whether a signed link has expired or soon will. Its `ex` is the expiry as hexadecimal Unix seconds, as Discord's
     * clients read it; a link without one, or one that can't be read, counts as expired.
     */
    private fun expired(link: String): Boolean {
        val start = link.indexOf("ex=")
        if (start < 0) return true
        var end = link.indexOf('&', start)
        if (end < 0) end = link.length
        val seconds = try {
            java.lang.Long.parseLong(link.substring(start + 3, end), 16)
        } catch (_: NumberFormatException) {
            return true
        }
        return seconds - MARGIN_SECONDS < System.currentTimeMillis() / 1000
    }

    /** Sends every link asked for and not answered yet, in batches, on one background thread. */
    private fun queue(ready: () -> Unit) {
        synchronized(this) {
            val pool = worker ?: Executors.newSingleThreadExecutor().also { worker = it }
            pool.execute {
                val waiting = synchronized(this) { asked.filter { it !in fresh } }
                if (waiting.isEmpty()) return@execute
                var got = false
                var at = 0
                while (at < waiting.size) {
                    val batch = waiting.subList(at, Math.min(at + BATCH, waiting.size))
                    at += BATCH
                    try {
                        val refreshed = refresh(batch)
                        synchronized(this) { fresh.putAll(refreshed) }
                        if (refreshed.isNotEmpty()) got = true
                    } catch (e: Throwable) {
                        logger.warn("Couldn't refresh ${batch.size} favorite attachment links: ${e.message}")
                    }
                }
                if (got) ready()
            }
        }
    }

    private fun refresh(links: List<String>): Map<String, String> {
        val body = JSONObject().put("attachment_urls", JSONArray(links))
        Http.Request.newDiscordRNRequest("/attachments/refresh-urls", "POST").use { request ->
            request.setRequestTimeout(15_000)
            request.setHeader("Content-Type", "application/json")
            request.executeWithBody(body.toString())
            val status = request.conn.responseCode
            if (status / 100 != 2) throw IllegalStateException("Discord answered $status")
            val answer = JSONObject(IOUtils.readAsText(request.conn.inputStream))
            val list = answer.optJSONArray("refreshed_urls") ?: return emptyMap()
            val out = HashMap<String, String>()
            var i = 0
            while (i < list.length()) {
                val each = list.optJSONObject(i++) ?: continue
                val original = each.optString("original")
                val refreshed = each.optString("refreshed")
                if (original.isNotEmpty() && refreshed.isNotEmpty()) out[original] = refreshed
            }
            return out
        }
    }
}
