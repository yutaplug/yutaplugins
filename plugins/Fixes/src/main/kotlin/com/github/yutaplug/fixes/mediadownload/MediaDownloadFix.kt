package com.github.yutaplug.fixes.mediadownload

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.api.message.attachment.MessageAttachmentType
import com.discord.api.message.embed.EmbedType
import com.discord.api.message.embed.MessageEmbed
import com.discord.utilities.embed.EmbedResourceUtils
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemAttachment
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemEmbed
import com.discord.widgets.chat.list.entries.AttachmentEntry
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.discord.widgets.chat.list.entries.EmbedEntry
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.OpenActivities
import java.util.EnumSet

/**
 * A download button ([DownloadButton]) on images, videos and GIFs in chat, without opening them first: attachments and
 * embeds here, and the tiles of Media groups and Components v2 where those fixes draw them.
 */
internal class MediaDownloadFix :
    Fix(
        "QuickDownload",
        "Download button on media",
        "Shows a download button on images, videos and GIFs in chat, so you don't have to open them first.",
    ) {
    private val kindOptions = linkedMapOf(
        MediaKind.IMAGE to FixOption("mediaDownloadImages", "Images", "Pictures sent as files.", true),
        MediaKind.VIDEO to FixOption("mediaDownloadVideos", "Videos", "Videos sent as files.", true),
        MediaKind.GIF to FixOption("mediaDownloadGifs", "GIFs", "GIFs sent as files, and from links like Tenor and GIPHY.", true),
        MediaKind.EMBED_IMAGE to FixOption(
            "mediaDownloadEmbedImages",
            "Images in embeds",
            "Pictures from links, and in bots' messages.",
            true,
        ),
        MediaKind.EMBED_VIDEO to FixOption(
            "mediaDownloadEmbedVideos",
            "Videos in embeds",
            "Videos from links, and in bots' messages. Ones that play on their own site, like YouTube's, can't be downloaded.",
            true,
        ),
    )

    override val fixOptions = kindOptions.values.toList()

    private val inlineId by lazy { Utils.getResId("chat_list_item_attachment_inline_media", "id") }
    private val embedInlineId by lazy { Utils.getResId("embed_inline_media", "id") }
    private val embedBoxId by lazy { Utils.getResId("embed_image_container", "id") }
    private val embedImageId by lazy { Utils.getResId("chat_list_item_embed_image", "id") }
    private val chatId by lazy { Utils.getResId("chat_list_recycler", "id") }

    override fun start(context: Context) {
        applyOptions()
        patcher.patch(
            WidgetChatListAdapterItemAttachment::class.java.getDeclaredMethod("onConfigure", Integer.TYPE, ChatListEntry::class.java),
            Hook { call ->
                val entry = call.args[1] as? AttachmentEntry ?: return@Hook
                val media = (call.thisObject as WidgetChatListAdapterItemAttachment).itemView.findViewById<FrameLayout>(inlineId) ?: return@Hook
                // Shown as a file card, which has its own button.
                if (media.visibility != View.VISIBLE) return@Hook
                val file = entry.attachment
                val covered = file.h() && entry.messageState?.visibleSpoilerEmbedMap?.containsKey(entry.embedIndex) != true
                val size = media.layoutParams
                val kind = MediaKind.ofFile(file.a(), file.e() == MessageAttachmentType.VIDEO)
                DownloadButton.show(media, kind, if (covered) null else file.f(), file.a(), size.width, size.height)
            },
        )
        patcher.patch(
            WidgetChatListAdapterItemEmbed::class.java.getDeclaredMethod("onConfigure", Integer.TYPE, ChatListEntry::class.java),
            Hook { call ->
                val embed = (call.args[1] as? EmbedEntry)?.embed ?: return@Hook
                val row = (call.thisObject as WidgetChatListAdapterItemEmbed).itemView
                val file = fileOf(embed)
                val kind = if (embed.k() == EmbedType.GIFV) MediaKind.GIF else MediaKind.ofEmbed(file, embed.k() == EmbedType.VIDEO)
                // An embed that's only its media, or the large image of one with text. Never both.
                val inline = row.findViewById<FrameLayout>(embedInlineId)
                if (inline != null && inline.visibility == View.VISIBLE) {
                    val size = inline.layoutParams
                    DownloadButton.show(inline, kind, file, null, size.width, size.height)
                    return@Hook
                }
                val box = row.findViewById<FrameLayout>(embedBoxId) ?: return@Hook
                if (box.visibility != View.VISIBLE) return@Hook
                val size = box.findViewById<View>(embedImageId)?.layoutParams ?: return@Hook
                DownloadButton.show(box, kind, file, null, size.width, size.height)
            },
        )
        redrawChats()
    }

    override fun stop(context: Context) {
        DownloadButton.shownOn = emptySet()
        Utils.mainThread.post { if (DownloadButton.shownOn.isEmpty()) DownloadButton.removeAll() }
    }

    /** Applies at once: only the open chats' rows have to be drawn again. */
    override fun onOptionChanged(option: FixOption) {
        if (!started) return
        applyOptions()
        redrawChats()
    }

    private fun applyOptions() {
        val kinds = EnumSet.noneOf(MediaKind::class.java)
        for ((kind, option) in kindOptions) if (isOptionOn(option)) kinds.add(kind)
        DownloadButton.shownOn = kinds
    }

    /**
     * What the viewer would download: the video or GIF itself, or the picture. Null for a video that plays on its
     * site's own page (YouTube), which has no file: Discord only proxies real video files.
     */
    private fun fileOf(embed: MessageEmbed): String? = when (embed.k()) {
        EmbedType.VIDEO -> embed.m()?.b()
        EmbedType.GIFV -> embed.m()?.let { it.b() ?: it.c() }
        else -> EmbedResourceUtils.INSTANCE.getPreviewImage(embed)?.a
    }

    /** Changed while a chat is open behind the settings: its rows follow without scrolling first. */
    private fun redrawChats() {
        Utils.mainThread.post {
            for (screen in OpenActivities.all()) {
                val root = screen.window?.peekDecorView() as? ViewGroup ?: continue
                root.findViewById<RecyclerView>(chatId)?.adapter?.notifyDataSetChanged()
            }
        }
    }
}
