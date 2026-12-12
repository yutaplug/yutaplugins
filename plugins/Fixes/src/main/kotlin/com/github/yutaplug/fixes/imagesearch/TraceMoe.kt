package com.github.yutaplug.fixes.imagesearch

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/** One anime scene trace.moe found. */
internal class SceneMatch(
    val title: String,
    /** Its AniList page, or empty. */
    val pageUrl: String,
    /** A frame of the scene. */
    val previewUrl: String,
    /** "Episode 3", or empty for a film or an unknown episode. */
    val episode: String,
    /** Where in the episode, in seconds. */
    val at: Double,
    /** 0 to 1; under about 0.9 a match is usually wrong. */
    val similarity: Double,
    val adult: Boolean,
)

/**
 * trace.moe's API (`/search`, no key needed; github.com/soruly/trace.moe-api): which anime scene a screenshot is from.
 * Searches without a key share a daily quota per connection (100 when checked) and run one at a time. trace.moe is
 * given the image's link first; when it can't download it, the image is downloaded here and uploaded instead.
 */
internal object TraceMoe {
    private const val ENDPOINT = "https://api.trace.moe/search?anilistInfo"
    private val TITLE_KEYS = arrayOf("english", "romaji", "native")
    /** A cap of this side, so a huge file isn't held in memory; trace.moe's own limit isn't documented. */
    private const val MAX_UPLOAD = 20 * 1024 * 1024

    /** Blocking. The scenes for [imageUrl], closest first. */
    fun search(imageUrl: String): List<SceneMatch> = try {
        request("$ENDPOINT&url=" + URLEncoder.encode(imageUrl, "UTF-8"), null)
    } catch (e: CouldNotFetch) {
        request(ENDPOINT, download(imageUrl))
    }

    private class CouldNotFetch : Exception()

    private fun request(address: String, upload: ByteArray?): List<SceneMatch> {
        val connection = URL(address).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 20_000
            connection.readTimeout = 60_000
            connection.setRequestProperty("Accept", "application/json")
            if (upload != null) {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/octet-stream")
                connection.outputStream.use { it.write(upload) }
            }
            val status = connection.responseCode
            val stream = if (status >= 400) connection.errorStream else connection.inputStream
            val text = stream?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
            val json = try {
                JSONObject(text)
            } catch (_: Throwable) {
                null
            }
            val error = json?.optString("error")?.trim() ?: ""
            if (status / 100 != 2 || json == null || error.isNotEmpty()) {
                if (upload == null && error.startsWith("Failed to fetch")) throw CouldNotFetch()
                throw SearchError(explain(status, error))
            }
            return parse(json)
        } finally {
            connection.disconnect()
        }
    }

    private fun explain(status: Int, error: String): String = when (status) {
        402 -> "trace.moe's daily searches for your connection are used up. Try again tomorrow."
        429 -> "trace.moe is getting too many searches. Try again in a minute."
        else -> if (error.isNotEmpty()) "trace.moe: $error" else "trace.moe didn't answer (HTTP $status)."
    }

    private fun parse(json: JSONObject): List<SceneMatch> {
        val found = ArrayList<SceneMatch>()
        val results = json.optJSONArray("result")
        var i = 0
        while (results != null && i < results.length()) {
            val result = results.optJSONObject(i++) ?: continue
            val anime = result.optJSONObject("anilist")
            val titles = anime?.optJSONObject("title")
            var title = ""
            for (key in TITLE_KEYS) {
                if (titles == null || titles.isNull(key)) continue
                title = titles.optString(key).trim()
                if (title.isNotEmpty()) break
            }
            if (title.isEmpty()) title = result.optString("filename")
            val episode = result.opt("episode")
            found.add(
                SceneMatch(
                    title = title,
                    pageUrl = anime?.optString("siteUrl") ?: "",
                    previewUrl = result.optString("image"),
                    episode = if (episode is Number) "Episode ${episode.toInt()}" else "",
                    at = result.optDouble("at", result.optDouble("from", 0.0)),
                    similarity = result.optDouble("similarity", 0.0),
                    adult = anime?.optBoolean("isAdult") == true,
                ),
            )
        }
        return found
    }

    /** "21:06" or "1:02:03". */
    fun time(seconds: Double): String {
        val total = seconds.toInt()
        val hours = total / 3600
        val minutes = total / 60 % 60
        val secs = total % 60
        return if (hours > 0) {
            String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, secs)
        } else {
            String.format(Locale.ROOT, "%d:%02d", minutes, secs)
        }
    }

    /** The image's bytes, for uploading it when trace.moe can't download it itself. */
    private fun download(imageUrl: String): ByteArray {
        val connection = URL(imageUrl).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 20_000
            connection.readTimeout = 60_000
            if (connection.responseCode / 100 != 2) throw SearchError("Couldn't download the image (HTTP ${connection.responseCode}).")
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            connection.inputStream.use { input ->
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                    if (out.size() > MAX_UPLOAD) throw SearchError("The image is too big to upload (over 20 MB).")
                }
            }
            return out.toByteArray()
        } catch (e: IOException) {
            throw SearchError("Couldn't download the image: ${e.message}")
        } finally {
            connection.disconnect()
        }
    }
}
