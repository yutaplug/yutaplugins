package com.github.yutaplug.fixes.channelmedia

import java.util.Locale

/** Asks Discord's media proxy for small stills instead of whole pictures, GIFs and videos. */
internal object PictureLinks {
    /** What's asked for anew each time. The rest of a link, like a file's signature, has to stay. */
    private val shape = setOf("width", "height", "format", "quality", "animated")

    /** A long strip is asked for at most this many times longer than its box, so it stays small. */
    private const val LONGEST = 4

    private fun isProxied(link: String) = link.contains("://media.discordapp.net/") || link.contains("://images-ext-")

    /**
     * [link], a picture or video of [width] by [height] (0 when unknown), as a still that covers [wide] by [tall]
     * pixels. The proxy crops to the size it's asked for, so it keeps its own shape.
     */
    fun filling(link: String, width: Int, height: Int, wide: Int, tall: Int): String {
        if (!isProxied(link)) return link
        val out = bare(link)
        if (width > 0 && height > 0 && wide > 0 && tall > 0) {
            // Never larger than it is.
            var scale = Math.min(1.0, Math.max(wide.toDouble() / width, tall.toDouble() / height))
            scale = Math.min(scale, LONGEST * Math.max(wide, tall).toDouble() / Math.max(width, height))
            out.append("width=").append(Math.max(1, Math.round(width * scale).toInt()))
            out.append("&height=").append(Math.max(1, Math.round(height * scale).toInt()))
            out.append('&')
        }
        return out.append("format=webp").toString()
    }

    /** [link] in a format this app can draw: iPhones' and other new ones it can't. */
    fun drawable(link: String): String {
        if (!isProxied(link)) return link
        val file = link.substringBefore('#').substringBefore('?').lowercase(Locale.ROOT)
        if (!file.endsWith(".avif") && !file.endsWith(".heic") && !file.endsWith(".heif")) return link
        return bare(link).append("format=webp").toString()
    }

    /** [link] without a size and format, ready for the next parameter. */
    private fun bare(link: String): StringBuilder {
        val whole = link.substringBefore('#')
        val out = StringBuilder(whole.substringBefore('?')).append('?')
        for (part in whole.substringAfter('?', "").split('&')) {
            if (part.isEmpty() || part.substringBefore('=').lowercase(Locale.ROOT) in shape) continue
            out.append(part).append('&')
        }
        return out
    }
}
