package com.github.yutaplug.fixes.mediadownload

/** What the download button can be turned on or off for: files people send, and the media of embeds. */
internal enum class MediaKind {
    IMAGE,
    VIDEO,
    GIF,
    EMBED_IMAGE,
    EMBED_VIDEO,
    ;

    companion object {
        /** The kind of a sent file, by its [name]. */
        fun ofFile(name: String, video: Boolean): MediaKind = when {
            video -> VIDEO
            isGif(name) -> GIF
            else -> IMAGE
        }

        /** The kind of an embed's media, or a bot layout's, by its link. GIFs count as GIFs wherever they are. */
        fun ofEmbed(url: String?, video: Boolean): MediaKind = when {
            video -> EMBED_VIDEO
            url != null && isGif(url) -> GIF
            else -> EMBED_IMAGE
        }

        private fun isGif(nameOrLink: String) = nameOrLink.substringBefore('?').lowercase().endsWith(".gif")
    }
}
