package com.github.yutaplug.fixes.imagesearch

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/** One place TinEye found the image: its copy there and the page it's on. */
internal class ImageMatch(
    val thumbnailUrl: String,
    val domain: String,
    /** The page the copy is on, or its image's own address when TinEye knows no page. */
    val pageUrl: String,
    val width: Int,
    val height: Int,
    /** When TinEye first saw it there ("2022-07-13"), or empty. */
    val firstSeen: String,
    /** Other pages on other sites with the same copy. */
    val morePages: Int,
)

/** A page of TinEye's answer. [searchKey] asks for the next pages without sending the image again. */
internal class MatchPage(val matches: List<ImageMatch>, val total: Int, val page: Int, val pages: Int, val searchKey: SearchKey)

/** What TinEye searched: the image's address, or its bytes when TinEye couldn't download it itself. */
internal class SearchKey(val imageUrl: String, val upload: ByteArray?)

/** TinEye couldn't search: its own words for why, when it gave them. */
internal class SearchError(message: String) : Exception(message)

/**
 * TinEye's search, through the JSON endpoint its own site uses (`POST /api/v1/result_json/`, no key needed): matches
 * by score, 10 a page. TinEye is given the image's address first; when it can't download it (it answers 422 with a
 * "Download Error"), the image is downloaded here and uploaded instead.
 */
internal object TinEye {
    private const val ENDPOINT = "https://tineye.com/api/v1/result_json/"
    private const val AGENT =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/139.0.0.0 Mobile Safari/537.36"
    private const val MAX_UPLOAD = 20 * 1024 * 1024

    /** Blocking. The first page for [imageUrl]. */
    fun search(imageUrl: String): MatchPage {
        val byAddress = SearchKey(imageUrl, null)
        return try {
            request(byAddress, 1)
        } catch (e: DownloadFailed) {
            request(SearchKey(imageUrl, download(imageUrl)), 1)
        }
    }

    /** Blocking. Another page of the same search. */
    fun page(key: SearchKey, page: Int): MatchPage = request(key, page)

    private class DownloadFailed : Exception()

    private fun request(key: SearchKey, page: Int): MatchPage {
        val boundary = "----FixesImageSearch" + UUID.randomUUID().toString().replace("-", "")
        val body = ByteArrayOutputStream()
        fun field(name: String, value: String) {
            body.write("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n".toByteArray())
        }
        field("sort", "score")
        field("order", "desc")
        field("page", page.toString())
        val upload = key.upload
        if (upload == null) {
            field("url", key.imageUrl)
        } else {
            body.write(
                (
                    "--$boundary\r\nContent-Disposition: form-data; name=\"image\"; filename=\"image\"\r\n" +
                        "Content-Type: application/octet-stream\r\n\r\n"
                    ).toByteArray(),
            )
            body.write(upload)
            body.write("\r\n".toByteArray())
        }
        body.write("--$boundary--\r\n".toByteArray())

        val connection = URL(ENDPOINT).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 20_000
            connection.readTimeout = 60_000
            connection.doOutput = true
            connection.setRequestProperty("User-Agent", AGENT)
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            connection.outputStream.use { it.write(body.toByteArray()) }
            val status = connection.responseCode
            val stream = if (status >= 400) connection.errorStream else connection.inputStream
            val text = stream?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
            val json = try {
                JSONObject(text)
            } catch (_: Throwable) {
                null
            }
            if (status / 100 != 2 || json == null) {
                val problem = json?.optJSONObject("suggestions")
                if (upload == null && problem?.optString("key") == "Download Error") throw DownloadFailed()
                throw SearchError(explain(status, problem))
            }
            return parse(json, key, page)
        } finally {
            connection.disconnect()
        }
    }

    private fun explain(status: Int, problem: JSONObject?): String {
        val described = problem?.optJSONArray("description")?.optString(0)?.trim() ?: ""
        if (described.isNotEmpty()) return described
        val titled = problem?.optString("title")?.trim() ?: ""
        if (titled.isNotEmpty()) return titled
        return when (status) {
            429 -> "TinEye is getting too many searches. Try again in a minute."
            else -> "TinEye didn't answer (HTTP $status)."
        }
    }

    private fun parse(json: JSONObject, key: SearchKey, page: Int): MatchPage {
        val found = ArrayList<ImageMatch>()
        val matches = json.optJSONArray("matches")
        var i = 0
        while (matches != null && i < matches.length()) {
            val match = matches.optJSONObject(i++) ?: continue
            val links = match.optJSONArray("backlinks")
            val first = links?.optJSONObject(0)
            val link = first?.optString("backlink")?.takeIf { it.isNotEmpty() } ?: first?.optString("url") ?: ""
            if (link.isEmpty()) continue
            found.add(
                ImageMatch(
                    thumbnailUrl = match.optString("image_url"),
                    domain = match.optString("domain").ifEmpty { hostOf(link) },
                    pageUrl = link,
                    width = match.optInt("width"),
                    height = match.optInt("height"),
                    firstSeen = match.optString("first_crawl_date").ifEmpty { first?.optString("crawl_date") ?: "" },
                    morePages = Math.max(0, (match.optJSONArray("domains")?.length() ?: 1) - 1),
                ),
            )
        }
        val total = json.optInt("num_matches", found.size)
        val pages = Math.max(1, json.optInt("total_pages", 1))
        return MatchPage(found, total, page, pages, key)
    }

    private fun hostOf(url: String): String = try {
        URL(url).host.removePrefix("www.")
    } catch (_: Throwable) {
        url
    }

    /** The image's bytes, for uploading it when TinEye can't download it itself. */
    private fun download(imageUrl: String): ByteArray {
        val connection = URL(imageUrl).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 20_000
            connection.readTimeout = 60_000
            connection.setRequestProperty("User-Agent", AGENT)
            if (connection.responseCode / 100 != 2) throw SearchError("Couldn't download the image (HTTP ${connection.responseCode}).")
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            connection.inputStream.use { input ->
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                    if (out.size() > MAX_UPLOAD) throw SearchError("The image is too big for TinEye (over 20 MB).")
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
