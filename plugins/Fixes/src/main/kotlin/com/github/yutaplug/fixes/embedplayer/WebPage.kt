package com.github.yutaplug.fixes.embedplayer

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPInputStream

/**
 * A site's answer to one request. Nothing about the user or Discord is ever sent: only the link's own address, with a
 * browser's or the site's own app's name.
 */
internal class WebPage(val status: Int, val address: String, val text: String, val cookies: Map<String, String>) {
    val ok: Boolean get() = status / 100 == 2

    companion object {
        const val BROWSER = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Safari/537.36"
        private const val MAX_SIZE = 8 * 1024 * 1024
        private const val MAX_MOVES = 6

        /**
         * Loads [address], or sends [body] to it. Redirects are followed by hand, since the cookies set on the way are
         * needed too (TikTok only gives a video to who has its page's).
         */
        fun load(address: String, headers: Map<String, String> = emptyMap(), body: String? = null): WebPage {
            val cookies = LinkedHashMap<String, String>()
            var at = address
            var moves = 0
            while (true) {
                val connection = URL(at).openConnection() as HttpURLConnection
                try {
                    connection.connectTimeout = 15_000
                    connection.readTimeout = 20_000
                    connection.instanceFollowRedirects = false
                    connection.setRequestProperty("User-Agent", BROWSER)
                    connection.setRequestProperty("Accept-Language", "en")
                    connection.setRequestProperty("Accept-Encoding", "gzip")
                    for ((name, value) in headers) connection.setRequestProperty(name, value)
                    if (cookies.isNotEmpty()) connection.setRequestProperty("Cookie", join(cookies))
                    if (body != null) {
                        connection.requestMethod = "POST"
                        connection.doOutput = true
                        connection.outputStream.use { it.write(body.toByteArray()) }
                    }
                    val status = connection.responseCode
                    for ((name, values) in connection.headerFields) {
                        if (name == null || !name.equals("Set-Cookie", ignoreCase = true)) continue
                        for (value in values) keep(value, cookies)
                    }
                    val next = connection.getHeaderField("Location")
                    if (status / 100 == 3 && next != null && body == null) {
                        if (++moves > MAX_MOVES) throw IOException("Too many redirects")
                        at = URL(URL(at), next).toString()
                        continue
                    }
                    val raw: InputStream? = if (status >= 400) connection.errorStream else connection.inputStream
                    val zipped = "gzip".equals(connection.contentEncoding, ignoreCase = true)
                    val text = raw?.use { read(if (zipped) GZIPInputStream(it) else it) } ?: ""
                    return WebPage(status, at, text, cookies)
                } finally {
                    connection.disconnect()
                }
            }
        }

        fun join(cookies: Map<String, String>): String = cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }

        private fun keep(header: String, into: MutableMap<String, String>) {
            val pair = header.substringBefore(';')
            val split = pair.indexOf('=')
            if (split > 0) into[pair.substring(0, split).trim()] = pair.substring(split + 1).trim()
        }

        private fun read(stream: InputStream): String {
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                out.write(buffer, 0, count)
                if (out.size() > MAX_SIZE) throw IOException("The answer is too long")
            }
            return out.toString("UTF-8")
        }
    }
}
