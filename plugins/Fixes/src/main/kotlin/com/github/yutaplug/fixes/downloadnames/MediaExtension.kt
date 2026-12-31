package com.github.yutaplug.fixes.downloadnames

import java.util.regex.Pattern

/** Finds the extension a downloaded picture, video or sound should have. */
internal object MediaExtension {
    private val known = hashSetOf(
        "png", "jpg", "jpeg", "jfif", "gif", "webp", "avif", "bmp", "svg", "heic", "heif", "tif", "tiff", "ico", "apng",
        "mp4", "m4v", "mov", "webm", "mkv", "avi", "3gp",
        "mp3", "m4a", "ogg", "opus", "wav", "flac", "aac",
    )

    /** At the end of a name. Some sites write it as `@jpeg`, or put a size after it (`.jpg:large`). */
    private val ending = Pattern.compile("[.@]([A-Za-z0-9]{2,5})(?::[A-Za-z0-9]+)?$")

    /** What a link asks the picture to be sent as, like `?format=jpg`. */
    private val asked = Pattern.compile("[?&]format=([A-Za-z0-9]+)")

    /** Whether [name] already ends like a media file's. */
    fun isIn(name: String): Boolean = known.contains(name.substringAfterLast('.', "").lowercase())

    /**
     * From a link, or null when it doesn't say. [link] is the whole decoded one: Discord's proxy keeps the original's
     * parameters in the middle of its own link. [last] is the last part of its path.
     */
    fun ofLink(link: String, last: String?): String? {
        // The proxy's own format comes last, and is the one it sends.
        var format: String? = null
        val formats = asked.matcher(link)
        while (formats.find()) checked(formats.group(1))?.let { format = it }
        if (format != null) return format
        val end = ending.matcher(last ?: return null)
        return if (end.find()) checked(end.group(1)) else null
    }

    /** From a response's Content-Type, or null when it isn't media. */
    fun ofType(contentType: String?): String? {
        val type = contentType?.substringBefore(';')?.trim()?.lowercase() ?: return null
        return when (type) {
            "image/svg+xml" -> "svg"
            "image/x-icon", "image/vnd.microsoft.icon" -> "ico"
            "video/quicktime" -> "mov"
            "video/x-matroska" -> "mkv"
            "audio/mpeg" -> "mp3"
            "audio/mp4", "audio/x-m4a" -> "m4a"
            "audio/x-wav" -> "wav"
            else -> {
                val media = type.startsWith("image/") || type.startsWith("video/") || type.startsWith("audio/")
                if (media) checked(type.substringAfter('/')) else null
            }
        }
    }

    private fun checked(extension: String?): String? {
        val found = extension?.lowercase() ?: return null
        return if (found == "jpeg") "jpg" else found.takeIf { known.contains(it) }
    }
}
