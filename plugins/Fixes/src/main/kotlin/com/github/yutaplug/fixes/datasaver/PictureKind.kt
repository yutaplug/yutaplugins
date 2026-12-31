package com.github.yutaplug.fixes.datasaver

/** What a picture on Discord's own servers is, told from its address. */
internal enum class PictureKind {
    /** Images, video covers and embeds' pictures in messages. */
    CHAT,
    AVATAR,
    SERVER_ICON,

    /** Emojis and stickers. */
    EXPRESSION,

    /** Banners, decorations, role icons, badges, app icons and so on. */
    OTHER,
    ;

    companion object {
        /** Null for pictures from anywhere else, like the GIF picker's from Tenor. */
        fun of(host: String?, path: String?): PictureKind? {
            if (host == null || path == null) return null
            // Pictures from links go through these: images-ext-1.discordapp.net/external/...
            if (host.startsWith("images-ext-") && host.endsWith(".discordapp.net")) return CHAT
            if (host != "cdn.discordapp.com" && host != "media.discordapp.net") return null
            return when (path.removePrefix("/").substringBefore('/')) {
                "attachments", "ephemeral-attachments", "external" -> CHAT
                "avatars", "embed", "channel-icons" -> AVATAR
                "icons" -> SERVER_ICON
                "emojis", "stickers" -> EXPRESSION
                // An avatar picked for one server: /guilds/{id}/users/{id}/avatars/...
                "guilds" -> if (path.contains("/avatars/")) AVATAR else OTHER
                else -> OTHER
            }
        }
    }
}
