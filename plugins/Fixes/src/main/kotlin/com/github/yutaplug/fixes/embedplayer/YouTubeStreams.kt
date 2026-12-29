package com.github.yutaplug.fixes.embedplayer

import com.aliucord.Logger
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask

/**
 * A YouTube video's files, asked for the way YouTube's own apps do. Its app for making videos is told every quality,
 * with the sound apart, and gets whole files, but no captions. Its iPhone app is told the same with captions, but the
 * files stop after about a minute. Its Android app gets one 360p file with sound, and livestreams' addresses.
 */
internal object YouTubeStreams {
    /** [wholeFile]: also find the 360p file with sound in it, for phones that can't join picture and sound. */
    fun resolve(id: String, wholeFile: Boolean): PlayableStream {
        // Both at once, so the captions don't make the video start later.
        val iphoneAnswer = FutureTask { ask(id, IPHONE, IPHONE_AGENT) }
        Thread(iphoneAnswer, "Fixes-YouTube").start()
        var makerSaid = ""
        val full = try {
            val answer = ask(id, MAKER, MAKER_AGENT)
            makerSaid = stateOf(answer)
            read(answer)?.takeIf { !it.live }
        } catch (e: Exception) {
            makerSaid = e.toString()
            null
        }
        val iphone = try {
            iphoneAnswer.get()
        } catch (e: ExecutionException) {
            if (full == null) throw e.cause ?: e
            JSONObject()
        }
        val first = full?.let { withCaptions(it, captionsOf(iphone)) } ?: read(iphone)
        if (first != null && !first.live && !wholeFile) return first
        val second = try {
            read(ask(id, ANDROID, ANDROID_AGENT))
        } catch (e: Exception) {
            if (first == null || first.live) throw e
            null
        }
        if (first != null && !first.live) {
            val whole = second?.versions?.firstOrNull { !it.silent } ?: return first
            return PlayableStream(
                first.title,
                versions = first.versions.filter { it.side != whole.side } .plus(whole).sortedByDescending { it.side },
                audio = first.audio,
                captions = first.captions,
                inPieces = true,
            )
        }
        if (second != null) return second
        // For the log people send: which of the apps were refused, and why.
        Logger("Fixes").warn("YouTube gave nothing for $id. Maker: $makerSaid. iPhone: ${stateOf(iphone)}")
        throw CantPlay(problemOf(iphone))
    }

    private fun stateOf(answer: JSONObject): String {
        val state = answer.optJSONObject("playabilityStatus") ?: return "no status"
        return "${state.optString("status")} ${state.optString("reason")}".trim()
    }

    /** [stream] with another answer's captions, when it has none of its own. */
    fun withCaptions(stream: PlayableStream, captions: List<CaptionTrack>): PlayableStream {
        if (stream.captions.isNotEmpty() || captions.isEmpty()) return stream
        return PlayableStream(stream.title, versions = stream.versions, audio = stream.audio, captions = captions, inPieces = stream.inPieces)
    }

    private fun ask(id: String, client: String, agent: String): JSONObject {
        val body = "{\"context\":{\"client\":$client},\"videoId\":\"$id\",\"contentCheckOk\":true,\"racyCheckOk\":true}"
        val page = WebPage.load(
            "https://www.youtube.com/youtubei/v1/player?prettyPrint=false",
            mapOf("Content-Type" to "application/json", "User-Agent" to agent),
            body,
        )
        if (!page.ok) throw CantPlay("YouTube didn't answer (${page.status})")
        return JSONObject(page.text)
    }

    /** What YouTube says is wrong with the video, or that it gave nothing to play. */
    fun problemOf(answer: JSONObject): String {
        val state = answer.optJSONObject("playabilityStatus")
        val reason = state?.optString("reason") ?: ""
        // It says to sign in, which can't be done here. It's about the connection, and often passes by itself.
        if (reason.contains("not a bot")) return "YouTube is refusing videos on your connection right now. Try again in a moment"
        return if (state?.optString("status") != "OK" && reason.isNotEmpty()) reason else "YouTube didn't give this video"
    }

    /** The answer's files, or null when there are none to play. A livestream only counts with its [PlayableStream.hls]. */
    fun read(answer: JSONObject): PlayableStream? {
        if (answer.optJSONObject("playabilityStatus")?.optString("status") != "OK") return null
        val details = answer.optJSONObject("videoDetails")
        val title = details?.optString("title")?.takeIf { it.isNotEmpty() }
        val data = answer.optJSONObject("streamingData") ?: return null
        val captions = captionsOf(answer)
        if (details?.optBoolean("isLive") == true) {
            val hls = data.optString("hlsManifestUrl")
            return PlayableStream(title, hls = hls.takeIf { it.isNotEmpty() } ?: return null, versions = LIVE_SIZES, live = true)
        }

        val versions = LinkedHashMap<Int, Version>()
        var audio: String? = null
        var audioScore = -1L
        val separate = data.optJSONArray("adaptiveFormats") ?: JSONArray()
        var index = 0
        while (index < separate.length()) {
            val format = separate.optJSONObject(index++) ?: continue
            val url = format.optString("url")
            if (url.isEmpty()) continue
            val type = format.optString("mimeType")
            // H.264 and AAC only: every phone plays them, and Android can put them in one file.
            if (type.startsWith("video/mp4") && type.contains("avc1")) {
                val version = versionOf(format, url, true)
                if (!versions.containsKey(version.side)) versions[version.side] = version
            } else if (type.startsWith("audio/mp4") && type.contains("mp4a")) {
                // A dubbed video has a sound per language. The default one can be a dub in the language that was asked
                // for, so its own is known by its kind: 4, or "original" in the link.
                val track = format.optJSONObject("audioTrack")
                val original = track == null || track.optString("id").endsWith(".4") || url.contains("acont%3Doriginal")
                var score = format.optLong("bitrate")
                if (original) score += 4_000_000_000L
                if (track?.optBoolean("audioIsDefault") == true) score += 2_000_000_000L
                // The same sound with its loud and quiet parts evened out.
                if (!format.optBoolean("isDrc")) score += 1_000_000_000L
                if (score > audioScore) {
                    audioScore = score
                    audio = url
                }
            }
        }
        val whole = data.optJSONArray("formats") ?: JSONArray()
        if (versions.isEmpty() || audio == null) versions.clear()
        index = 0
        while (index < whole.length()) {
            val format = whole.optJSONObject(index++) ?: continue
            val url = format.optString("url")
            if (url.isEmpty() || !format.optString("mimeType").startsWith("video/mp4")) continue
            val version = versionOf(format, url, false)
            if (!versions.containsKey(version.side)) versions[version.side] = version
        }
        if (versions.isEmpty()) return null
        return PlayableStream(title, versions = versions.values.sortedByDescending { it.side }, audio = audio, captions = captions, inPieces = true)
    }

    private fun versionOf(format: JSONObject, url: String, silent: Boolean): Version {
        val width = format.optInt("width")
        val height = format.optInt("height")
        // "1080p60": its number is the quality's name, which isn't always the exact height.
        val label = format.optString("qualityLabel")
        val named = label.substringBefore('p').toIntOrNull()
        val side = named ?: Math.min(width, height)
        return Version(label.ifEmpty { "${side}p" }, side, width, height, url, silent)
    }

    private fun captionsOf(answer: JSONObject): List<CaptionTrack> {
        val tracks = answer.optJSONObject("captions")?.optJSONObject("playerCaptionsTracklistRenderer")?.optJSONArray("captionTracks")
            ?: return emptyList()
        val found = ArrayList<CaptionTrack>()
        var index = 0
        while (index < tracks.length()) {
            val track = tracks.optJSONObject(index++) ?: continue
            val url = track.optString("baseUrl")
            if (url.isEmpty()) continue
            val name = track.optJSONObject("name")
            val label = name?.optJSONArray("runs")?.optJSONObject(0)?.optString("text")
                ?: name?.optString("simpleText")
                ?: track.optString("languageCode")
            // The last format wins, and the Android app's links already name one.
            found.add(CaptionTrack(label, withoutFormat(url) + "&fmt=vtt"))
        }
        return found
    }

    private fun withoutFormat(url: String): String {
        val start = url.indexOf("&fmt=")
        if (start < 0) return url
        val end = url.indexOf('&', start + 1)
        return url.substring(0, start) + if (end < 0) "" else url.substring(end)
    }

    /** The qualities to choose from in a livestream: the stream uses the closest it has. */
    val LIVE_SIZES = arrayOf(1080, 720, 480, 360, 240, 144).map { Version("${it}p", it, (it * 16 + 8) / 9, it, null, false) }

    private const val MAKER_AGENT = "com.google.ios.youtubeproducer/0.147.945 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"
    private const val MAKER =
        "{\"clientName\":\"IOS_PRODUCER\",\"clientVersion\":\"0.147.945\",\"deviceMake\":\"Apple\",\"deviceModel\":\"iPhone16,2\"," +
            "\"osName\":\"iPhone\",\"osVersion\":\"18.3.2.22D82\",\"hl\":\"en\"}"
    private const val IPHONE_AGENT = "com.google.ios.youtube/21.02.3 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"
    private const val IPHONE =
        "{\"clientName\":\"IOS\",\"clientVersion\":\"21.02.3\",\"deviceMake\":\"Apple\",\"deviceModel\":\"iPhone16,2\"," +
            "\"osName\":\"iPhone\",\"osVersion\":\"18.3.2.22D82\",\"hl\":\"en\"}"
    private const val ANDROID_AGENT = "com.google.android.youtube/21.02.35 (Linux; U; Android 11) gzip"
    private const val ANDROID =
        "{\"clientName\":\"ANDROID\",\"clientVersion\":\"21.02.35\",\"androidSdkVersion\":30,\"osName\":\"Android\"," +
            "\"osVersion\":\"11\",\"hl\":\"en\"}"
}
