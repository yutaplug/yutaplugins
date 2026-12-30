package com.github.yutaplug.fixes.channelmedia

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.regex.Pattern

/**
 * Takes the pictures, videos, files or links out of a message the search found: its own, those of the message it
 * forwards, and those in a bot's newer layouts.
 */
internal object FoundReader {
    private const val SPOILER_FLAG = 1 shl 3

    private val LINK = Pattern.compile("https?://[^\\s<>\"]+", Pattern.CASE_INSENSITIVE)
    private val HIDDEN_TEXT = Pattern.compile("\\|\\|(.+?)\\|\\|", Pattern.DOTALL)

    private val PICTURES = setOf("png", "jpg", "jpeg", "gif", "webp", "avif", "heic", "heif")
    private val VIDEOS = setOf("mp4", "mov", "webm", "m4v")

    fun read(tab: MediaTab, message: JSONObject): List<Found> {
        val author = message.optJSONObject("author") ?: return emptyList()
        val name = text(author, "global_name") ?: text(author, "username") ?: return emptyList()
        val sender = Sender(
            author.optString("id").toLongOrNull() ?: return emptyList(),
            name,
            text(author, "avatar"),
            author.optString("discriminator").toIntOrNull() ?: 0,
        )
        val from = FoundIn(
            message.optString("id").toLongOrNull() ?: return emptyList(),
            message.optString("channel_id").toLongOrNull() ?: 0L,
            sender,
        )
        val found = ArrayList<Found>()
        readPart(tab, from, message, true, found)
        each(message.optJSONArray("message_snapshots")) { snapshot, _ ->
            snapshot.optJSONObject("message")?.let { readPart(tab, from, it, false, found) }
        }
        return found
    }

    private fun readPart(tab: MediaTab, from: FoundIn, part: JSONObject, own: Boolean, into: MutableList<Found>) {
        val attachments = part.optJSONArray("attachments")
        val embeds = part.optJSONArray("embeds")
        val content = text(part, "content") ?: ""
        if (tab == MediaTab.LINKS) {
            readLinks(from, content, embeds, into)
            return
        }
        each(attachments) { file, place ->
            val found = file(from, file, text(file, "filename") ?: "", if (own) place else -1)
            if (found != null && (tab == MediaTab.FILES || found.canView)) into.add(found)
        }
        if (tab == MediaTab.MEDIA) {
            val hidden = hiddenIn(content)
            val before = attachments?.length() ?: 0
            each(embeds) { embed, place -> media(from, embed, hidden, if (own) before + place else -1)?.let(into::add) }
        }
        readLayout(tab, from, part.optJSONArray("components"), into)
    }

    // region files

    /** An attachment, or a file in a layout. A picture or video only counts as one with a size, as in the chat. */
    private fun file(from: FoundIn, file: JSONObject, name: String, number: Int): Found? {
        val link = text(file, "url") ?: return null
        val source = text(file, "proxy_url")
        val width = file.optInt("width", 0)
        val height = file.optInt("height", 0)
        val type = text(file, "content_type") ?: ""
        val ending = endingOf(name)
        val kind = when {
            source == null || width <= 0 || height <= 0 -> FoundKind.FILE
            ending in PICTURES || ending.isEmpty() && type.startsWith("image/") -> FoundKind.PICTURE
            ending in VIDEOS || ending.isEmpty() && type.startsWith("video/") -> FoundKind.VIDEO
            else -> FoundKind.FILE
        }
        return Found(
            message = from,
            kind = kind,
            title = text(file, "title") ?: name,
            link = link,
            source = source,
            picture = if (kind == FoundKind.FILE) null else source,
            width = width,
            height = height,
            size = file.optLong("size", -1L),
            isSpoiler = name.startsWith("SPOILER_") || file.optInt("flags", 0) and SPOILER_FLAG != 0,
            number = number,
        )
    }

    /** Media galleries and files in a bot's layout, which can be inside of containers. */
    private fun readLayout(tab: MediaTab, from: FoundIn, components: JSONArray?, into: MutableList<Found>) {
        each(components) { component, _ ->
            when (component.optInt("type")) {
                GALLERY -> each(component.optJSONArray("items")) { item, _ -> laidOut(tab, from, item, "media", into) }
                FILE -> if (tab == MediaTab.FILES) laidOut(tab, from, component, "file", into)
            }
            readLayout(tab, from, component.optJSONArray("components"), into)
        }
    }

    private fun laidOut(tab: MediaTab, from: FoundIn, item: JSONObject, field: String, into: MutableList<Found>) {
        val media = item.optJSONObject(field) ?: return
        val link = text(media, "url") ?: return
        val whole = JSONObject(media.toString())
        if (item.optBoolean("spoiler")) whole.put("flags", SPOILER_FLAG)
        if (item.has("size")) whole.put("size", item.optLong("size", -1L))
        val found = file(from, whole, text(item, "name") ?: nameIn(link), -1) ?: return
        // A gallery's picture is only a file of the message when it was uploaded with it.
        if (tab == MediaTab.FILES || found.canView) into.add(found)
    }

    // endregion

    // region embeds

    private fun media(from: FoundIn, embed: JSONObject, hidden: List<String>, number: Int): Found? {
        val link = text(embed, "url")
        val type = text(embed, "type")
        val video = embed.optJSONObject("video")
        val still = embed.optJSONObject("thumbnail") ?: embed.optJSONObject("image")
        val picture = still?.let { text(it, "proxy_url") }
        // Discord only has a site's video itself when it proxies it. YouTube's is the address of its player.
        val playable = video?.let { text(it, "proxy_url") ?: text(it, "url")?.takeIf { url -> endingOf(nameIn(url)) in VIDEOS } }
        val kind = when {
            playable != null -> if (type == "gifv") FoundKind.GIF else FoundKind.VIDEO
            picture == null -> return null
            type == "image" -> FoundKind.PICTURE
            type == "video" || type == "gifv" -> FoundKind.SITE_VIDEO
            else -> return null
        }
        val sized = if (kind == FoundKind.PICTURE || video == null || video.optInt("width") <= 0) still else video
        val opened = link ?: playable ?: still?.let { text(it, "url") } ?: return null
        return Found(
            message = from,
            kind = kind,
            title = text(embed, "title") ?: nameIn(opened),
            link = opened,
            source = playable ?: picture,
            picture = picture ?: playable,
            width = sized?.optInt("width", 0) ?: 0,
            height = sized?.optInt("height", 0) ?: 0,
            size = -1L,
            isSpoiler = link != null && hidden.any { it.contains(link) },
            number = number,
        )
    }

    private fun hiddenIn(content: String): List<String> {
        if (!content.contains("||")) return emptyList()
        val hidden = ArrayList<String>()
        val matcher = HIDDEN_TEXT.matcher(content)
        while (matcher.find()) hidden.add(matcher.group(1)!!)
        return hidden
    }

    // endregion

    // region links

    /**
     * The links in the text, each with the title and picture of its embed. An embed can have another address than the
     * link it's for (youtu.be), so when as many of both are left, they belong together in that order. Embeds of a
     * message without any links are a bot's own, and their links count too.
     */
    private fun readLinks(from: FoundIn, content: String, embeds: JSONArray?, into: MutableList<Found>) {
        val links = linksIn(content)
        val previews = ArrayList<JSONObject>()
        each(embeds) { embed, _ -> if (text(embed, "url") != null) previews.add(embed) }

        val matched = HashMap<String, JSONObject>()
        for (link in links) {
            val at = previews.indexOfFirst { same(text(it, "url")!!, link) }
            if (at >= 0) matched[link] = previews.removeAt(at)
        }
        val alone = links.filter { it !in matched }
        if (alone.isNotEmpty() && alone.size == previews.size) {
            alone.forEachIndexed { place, link -> matched[link] = previews[place] }
        }
        // Without an embed, newer Discord titles it with the message, which is often only the link. Not with a spoiler.
        val words = if (content.contains("||")) null else content.trim().take(MAX_TITLE).replace('\n', ' ')
        for (link in links) into.add(link(from, link, matched[link], words))
        if (links.isEmpty()) {
            val told = HashSet<String>()
            for (embed in previews) {
                val link = text(embed, "url")!!
                // One embed can come as several, one for each of its pictures.
                if (told.add(link)) into.add(link(from, link, embed, null))
            }
        }
    }

    private fun link(from: FoundIn, link: String, embed: JSONObject?, words: String?): Found {
        val still = embed?.let { it.optJSONObject("thumbnail") ?: it.optJSONObject("image") }
        return Found(
            message = from,
            kind = FoundKind.LINK,
            title = embed?.let { text(it, "title") } ?: words ?: link,
            link = link,
            source = null,
            picture = still?.let { text(it, "proxy_url") },
            width = still?.optInt("width", 0) ?: 0,
            height = still?.optInt("height", 0) ?: 0,
            size = -1L,
            isSpoiler = false,
            number = -1,
        )
    }

    /** Each link in [content] once, in its order. */
    fun linksIn(content: String): List<String> {
        val links = LinkedHashSet<String>()
        val matcher = LINK.matcher(content)
        while (matcher.find()) {
            val link = trimmed(matcher.group())
            if (link.length > "https://".length) links.add(link)
        }
        return ArrayList(links)
    }

    /** Without what follows the link: a spoiler's end, the bracket of a link with a text, or a sentence's end. */
    private fun trimmed(link: String): String {
        var end = link.indexOf("||").let { if (it < 0) link.length else it }
        var open = 0
        var i = 0
        while (i < end) {
            val letter = link[i]
            if (letter == '(') open++
            if (letter == ')' && --open < 0) end = i
            i++
        }
        while (end > 0 && link[end - 1] in ".,:;!?'*~`") end--
        return link.substring(0, end)
    }

    private fun same(one: String, other: String) = one.trimEnd('/').equals(other.trimEnd('/'), ignoreCase = true)

    // endregion

    private fun nameIn(link: String): String {
        val path = link.substringBefore('#').substringBefore('?').trimEnd('/')
        return path.substringAfterLast('/')
    }

    private fun endingOf(name: String) = name.substringAfterLast('.', "").lowercase(Locale.ROOT)

    /** A field's text, or null when it's missing, null or empty. */
    private fun text(from: JSONObject, field: String): String? =
        if (from.isNull(field)) null else from.optString(field).takeIf { it.isNotEmpty() }

    private inline fun each(array: JSONArray?, act: (JSONObject, Int) -> Unit) {
        val count = array?.length() ?: return
        var i = 0
        while (i < count) {
            array.optJSONObject(i)?.let { act(it, i) }
            i++
        }
    }

    /** Titles have one line. */
    private const val MAX_TITLE = 150

    /** Component types. */
    private const val GALLERY = 12
    private const val FILE = 13
}
