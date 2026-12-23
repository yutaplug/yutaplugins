package com.github.yutaplug.fixes.fakenitro

import java.net.URLDecoder
import java.net.URLEncoder
import java.util.regex.Pattern

/**
 * Emojis and stickers as links to their pictures on Discord's servers, and back. Only text in and out, so it's unit
 * tested. Code (between backticks) is always left as it was written.
 */
internal object MediaLinks {
    /** A sticker found in a message. */
    class FoundSticker(val id: Long, val kind: Kind, val name: String)

    enum class Kind { STILL, ANIMATED, GIF }

    /** Tells whether the emoji with this id has to be sent as a link. */
    fun interface EmojiCheck {
        fun needsLink(id: Long, animated: Boolean): Boolean
    }

    private const val CODE = "(`+).+?\\1(?!`)"

    /** 2 = "a" when animated, 3 = name, 4 = id. An escaped one matches without them. */
    private val emojiTag = Pattern.compile("$CODE|\\\\<a?:\\w+:\\d+>|<(a?):(\\w{1,32}):(\\d{15,20})>", Pattern.DOTALL)

    private const val HOSTS = "https://(?:cdn\\.discordapp\\.com|media\\.discordapp\\.net)"
    private const val QUERY = "(\\?[^\\s<>()\\[\\]|]*)?"
    private const val EMOJI_URL = "$HOSTS/emojis/(\\d{15,20})\\.(webp|png|gif|jpe?g)$QUERY"
    private const val STICKER_URL = "$HOSTS/stickers/(\\d{15,20})\\.(webp|png|gif)$QUERY"

    private val emojiLinks = linkPattern(EMOJI_URL)
    private val stickerLinks = linkPattern(STICKER_URL)

    /**
     * `[text](url)` (2 = text, then 3 to 5 for the url) or the url alone (6 to 8). Not `<url>` (its sender wanted a
     * plain link), nor one right after a spoiler's bars.
     */
    private fun linkPattern(url: String) =
        Pattern.compile("$CODE|\\[([^\\[\\]\\n]{1,64})\\]\\(<?$url>?\\)|(?<![<|])$url", Pattern.DOTALL)

    const val EMOJI_SIZE = 48
    const val STICKER_SIZE = 160

    /**
     * Link text that can't be seen (a blank braille pattern). Discord doesn't make a link of one whose text is only
     * zero-width characters or special spaces, and shows it as it was typed instead.
     */
    const val INVISIBLE = "\u2800"

    fun emojiLink(id: Long, name: String, animated: Boolean, size: Int = EMOJI_SIZE): String =
        "https://cdn.discordapp.com/emojis/$id.${if (animated) "gif" else "webp"}?size=$size&name=$name"

    fun stickerLink(id: Long, kind: Kind, name: String, size: Int = STICKER_SIZE): String {
        val file = when (kind) {
            Kind.GIF -> "$id.gif?size=$size"
            Kind.ANIMATED -> "$id.webp?size=$size&animated=true"
            Kind.STILL -> "$id.webp?size=$size"
        }
        return "https://media.discordapp.net/stickers/$file&name=${URLEncoder.encode(name, "UTF-8")}"
    }

    /**
     * [text] with the emojis that [check] picks as links. A message that's only one emoji becomes the bare link, which
     * Discord hides behind the picture; between text it's a link with the emoji's name,
     * or with [invisible] one with text that can't be seen. With [plain] it's the bare link there too, with spaces
     * around it, as Discord would take what's right after it as a part of it.
     */
    fun emojisToLinks(
        text: String,
        size: Int = EMOJI_SIZE,
        invisible: Boolean = false,
        plain: Boolean = false,
        check: EmojiCheck,
    ): String {
        if (!text.contains(":") || !text.contains("<")) return text
        val found = emojiTag.matcher(text)
        val only = text.trim()
        val out = StringBuilder()
        var from = 0
        while (found.find()) {
            val id = found.group(4)?.toLongOrNull() ?: continue
            val animated = found.group(2) == "a"
            if (!check.needsLink(id, animated)) continue
            val name = found.group(3)!!
            val link = emojiLink(id, name, animated, size)
            if (found.group() == only) return link
            out.append(text, from, found.start())
            from = found.end()
            if (plain) {
                if (out.isNotEmpty() && !Character.isWhitespace(out[out.length - 1])) out.append(' ')
                out.append(link)
                if (from < text.length && !Character.isWhitespace(text[from])) out.append(' ')
            } else {
                out.append('[').append(if (invisible) INVISIBLE else name).append("](").append(link).append(')')
            }
        }
        return if (from == 0) text else out.append(text, from, text.length).toString()
    }

    /** [text] with the links to emojis as emojis, or null when it has none. Their ids are added to [ids]. */
    fun linksToEmojis(text: String, ids: MutableSet<Long>): String? {
        val found = emojiLinks.matcher(text)
        val out = StringBuilder()
        var from = 0
        while (found.find()) {
            val at = if (found.group(3) != null) 3 else 6
            val id = found.group(at)?.toLongOrNull() ?: continue
            val query = found.group(at + 2) ?: ""
            val animated = found.group(at + 1) == "gif" || parameter(query, "animated") == "true"
            val name = emojiName(parameter(query, "name")) ?: emojiName(found.group(2)) ?: "emoji"
            ids.add(id)
            out.append(text, from, found.start()).append(if (animated) "<a:" else "<:").append(name).append(':').append(id).append('>')
            from = found.end()
        }
        return if (from == 0) null else out.append(text, from, text.length).toString()
    }

    /** [text] without its links to stickers, or null when it has none. The stickers are added to [stickers]. */
    fun takeStickers(text: String, stickers: MutableList<FoundSticker>): String? {
        val found = stickerLinks.matcher(text)
        val out = StringBuilder()
        var from = 0
        while (stickers.size < MOST_STICKERS && found.find()) {
            val at = if (found.group(3) != null) 3 else 6
            val id = found.group(at)?.toLongOrNull() ?: continue
            val query = found.group(at + 2) ?: ""
            val kind = when {
                found.group(at + 1) == "gif" -> Kind.GIF
                parameter(query, "animated") == "true" -> Kind.ANIMATED
                else -> Kind.STILL
            }
            stickers.add(FoundSticker(id, kind, parameter(query, "name") ?: found.group(2) ?: "Sticker"))
            out.append(text, from, found.start())
            from = found.end()
        }
        return if (from == 0) null else out.append(text, from, text.length).toString().trim()
    }

    /** A name an emoji can have, from a link's text or parameter (":name:" too). */
    private fun emojiName(text: String?): String? {
        val name = text?.trim()?.trim(':') ?: return null
        if (name.isEmpty() || name.length > 32) return null
        for (letter in name) if (letter != '_' && !(letter.code < 128 && Character.isLetterOrDigit(letter))) return null
        return name
    }

    private fun parameter(query: String, name: String): String? {
        for (part in query.removePrefix("?").split("&")) {
            if (!part.startsWith("$name=")) continue
            val value = try {
                URLDecoder.decode(part.substring(name.length + 1), "UTF-8")
            } catch (e: IllegalArgumentException) {
                return null
            }
            return if (value.isEmpty()) null else value
        }
        return null
    }

    private const val MOST_STICKERS = 3
}
