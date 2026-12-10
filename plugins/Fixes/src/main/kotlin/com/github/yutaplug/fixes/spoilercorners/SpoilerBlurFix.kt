package com.github.yutaplug.fixes.spoilercorners

import android.content.Context
import android.view.View
import android.view.ViewGroup
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemAttachment
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemEmbed
import com.discord.widgets.chat.list.entries.AttachmentEntry
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.discord.widgets.chat.list.entries.EmbedEntry
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.ThemeUi
import java.util.WeakHashMap

/**
 * Hidden spoiler images show a blurred copy of the image under their SPOILER label, like desktop ([SpoilerPreview]).
 */
internal class SpoilerBlurFix :
    Fix(
        "BlurredSpoilers",
        "Blurred spoilers",
        "Hidden spoiler images show a blurred preview under their label, like desktop. It's a tiny copy of the image " +
            "(a few kilobytes), so it costs almost nothing.",
    ) {
    private val attachmentCover by lazy { Utils.getResId("chat_list_item_attachment_spoiler", "id") }
    private val embedCover by lazy { Utils.getResId("chat_list_item_embed_spoiler", "id") }

    override fun start(context: Context) {
        patcher.patch(
            WidgetChatListAdapterItemAttachment::class.java.getDeclaredMethod("onConfigure", Integer.TYPE, ChatListEntry::class.java),
            Hook { call ->
                val row = (call.thisObject as WidgetChatListAdapterItemAttachment).itemView
                val cover = row.findViewById<ViewGroup>(attachmentCover) ?: return@Hook
                if (cover.visibility != View.VISIBLE) return@Hook
                // Only pictures and videos have a size; a spoilered file has nothing to show.
                val media = (call.args[1] as? AttachmentEntry)?.attachment?.takeIf { it.g() != null }
                show(cover, media?.c(), media?.g(), media?.b())
            },
        )
        patcher.patch(
            WidgetChatListAdapterItemEmbed::class.java.getDeclaredMethod("onConfigure", Integer.TYPE, ChatListEntry::class.java),
            Hook { call ->
                val cover = (call.thisObject as WidgetChatListAdapterItemEmbed).itemView.findViewById<ViewGroup>(embedCover)
                    ?: return@Hook
                if (cover.visibility != View.VISIBLE) return@Hook
                val embed = (call.args[1] as? EmbedEntry)?.embed
                val image = embed?.f()?.takeIf { it.b() != null }
                val thumbnail = embed?.h()?.takeIf { it.b() != null }
                when {
                    image != null -> show(cover, image.b(), image.d(), image.a())
                    thumbnail != null -> show(cover, thumbnail.b(), thumbnail.d(), thumbnail.a())
                    else -> show(cover, null, null, null)
                }
            },
        )
    }

    private fun show(cover: ViewGroup, proxyUrl: String?, width: Int?, height: Int?) {
        SpoilerPreview.show(cover, proxyUrl, width, height, ThemeUi.dp(cover.context, SpoilerCornersFix.CORNER_DP).toFloat())
        if (proxyUrl != null) shown[cover] = true
    }

    /** Covers given a blurred copy, to hide it when the fix stops. */
    private val shown = WeakHashMap<ViewGroup, Boolean>()

    override fun stop(context: Context) {
        for (cover in ArrayList(shown.keys)) SpoilerPreview.hide(cover)
        shown.clear()
    }
}
