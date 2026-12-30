package com.github.yutaplug.fixes.channelmedia

import android.content.Context
import com.discord.player.MediaType
import com.discord.stores.StoreStream
import com.github.yutaplug.fixes.embedplayer.VideoViewer
import com.github.yutaplug.fixes.mediagroups.Viewable

/** The page's tabs, with the name Discord's search has for each and what it looks for. */
internal enum class MediaTab(val title: String, val query: String, val has: List<String>, val nothing: String) {
    MEDIA("Media", "media", listOf("image", "video"), "No images or videos here yet"),
    FILES("Files", "files", listOf("file"), "No files here yet"),
    LINKS("Links", "links", listOf("link"), "No links here yet"),
}

/** Who sent something, as the search tells it. */
internal class Sender(val id: Long, val name: String, val avatar: String?, val discriminator: Int)

/** The message something is in. */
internal class FoundIn(val messageId: Long, val channelId: Long, val sender: Sender) {
    /** When it was sent, in milliseconds: a message's id has it. */
    val time: Long get() = (messageId shr 22) + 1420070400000L
}

internal enum class FoundKind {
    PICTURE,
    VIDEO,

    /** A video that plays by itself, over and over, like Tenor's. */
    GIF,

    /** A video that only plays on its own site, like YouTube's. */
    SITE_VIDEO,
    FILE,
    LINK,
}

/** One picture, video, file or link of a message. */
internal class Found(
    val message: FoundIn,
    val kind: FoundKind,
    /** A file's name or a link's title. */
    val title: String,
    /** What's opened, copied and downloaded. */
    val link: String,
    /** The picture itself, or the video, from Discord's media proxy. */
    private val source: String?,
    /** What its preview is made from, or null when it has none. */
    val picture: String?,
    val width: Int,
    val height: Int,
    /** In bytes, or -1. */
    val size: Long,
    private val isSpoiler: Boolean,
    /** Its number among the message's attachments and embeds, as Discord counts spoilers, or -1 in a forward. */
    private val number: Int,
) : Viewable {
    private var seen = false

    /** Whether Discord's media screen can show it. */
    val canView get() = source != null && (kind == FoundKind.PICTURE || kind == FoundKind.VIDEO || kind == FoundKind.GIF)

    /** The file to download. An embed's link can be a whole page, but its picture or video is a file. Null for links. */
    val file: String? get() = when {
        kind == FoundKind.FILE || size >= 0 -> link
        canView -> source
        else -> null
    }

    override val isVideo get() = kind == FoundKind.VIDEO

    val isMoving get() = kind == FoundKind.VIDEO || kind == FoundKind.GIF || kind == FoundKind.SITE_VIDEO

    override val isCovered get() = isSpoiler && !seen

    /** Also in the chat, as tapping it there does. */
    override fun uncover() {
        if (!isCovered) return
        seen = true
        if (number >= 0) StoreStream.getMessageState().revealSpoilerEmbed(message.messageId, number)
    }

    override fun thumbs(size: Int): List<String> = listOfNotNull(preview(size, size))

    /** A still picture of it that fills [wide] by [tall] pixels. */
    fun preview(wide: Int, tall: Int): String? = picture?.let { PictureLinks.filling(it, width, height, wide, tall) }

    override fun open(context: Context) {
        val media = source ?: return
        when (kind) {
            FoundKind.PICTURE -> VideoViewer.show(context, title, link, null, PictureLinks.drawable(media), width, height, null)
            FoundKind.GIF -> VideoViewer.show(context, title, link, media, picture ?: media, width, height, MediaType.GIFV)
            else -> VideoViewer.show(context, title, link, media, picture ?: media, width, height, MediaType.VIDEO)
        }
    }
}
