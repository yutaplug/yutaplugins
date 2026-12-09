package com.github.yutaplug.fixes.spoilercorners

import android.content.Context
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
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
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.ThemeUi

/**
 * Hidden spoiler images, like desktop:
 * - rounded: the cover is a plain square of color, while the image under it (and every image that isn't a spoiler)
 *   is a card with 8dp corners, so the cover's corners stuck out. Its color moves into a rounded shape, once per
 *   row view (rows are reused, and keep it);
 * - blurred ([blurOption]): a blurred copy of the image shows under the SPOILER label ([SpoilerPreview]).
 */
internal class SpoilerCornersFix :
    Fix(
        "RoundedSpoilers",
        "Spoiler images",
        "Hidden spoiler images have rounded corners like other images, instead of square ones, and show a blurred " +
            "preview like desktop.",
    ) {
    val blurOption = FixOption(
        "spoilerBlur",
        "Blur spoiler images",
        "Shows a blurred copy of a hidden spoiler image under its label. It's a tiny copy of the image (a few " +
            "kilobytes), so it costs almost nothing.",
        true,
    )

    override val fixOptions
        get() = listOf(blurOption)

    private val attachmentCover by lazy { Utils.getResId("chat_list_item_attachment_spoiler", "id") }
    private val embedCover by lazy { Utils.getResId("chat_list_item_embed_spoiler", "id") }

    override fun start(context: Context) {
        val blur = isOptionOn(blurOption)
        patcher.patch(
            WidgetChatListAdapterItemAttachment::class.java.getDeclaredMethod("onConfigure", Integer.TYPE, ChatListEntry::class.java),
            Hook { call ->
                val cover = (call.thisObject as WidgetChatListAdapterItemAttachment).itemView.findViewById<ViewGroup>(attachmentCover)
                    ?: return@Hook
                round(cover)
                if (!blur) return@Hook SpoilerPreview.hide(cover)
                val attachment = (call.args[1] as? AttachmentEntry)?.attachment
                // Only pictures and videos have a size; a spoilered file has nothing to show.
                val media = attachment?.takeIf { it.g() != null }
                SpoilerPreview.show(cover, media?.c(), media?.g(), media?.b(), corner(cover))
            },
        )
        patcher.patch(
            WidgetChatListAdapterItemEmbed::class.java.getDeclaredMethod("onConfigure", Integer.TYPE, ChatListEntry::class.java),
            Hook { call ->
                val cover = (call.thisObject as WidgetChatListAdapterItemEmbed).itemView.findViewById<ViewGroup>(embedCover)
                    ?: return@Hook
                round(cover)
                if (!blur) return@Hook SpoilerPreview.hide(cover)
                val embed = (call.args[1] as? EmbedEntry)?.embed
                val image = embed?.f()
                val thumbnail = embed?.h()
                when {
                    image?.b() != null -> SpoilerPreview.show(cover, image.b(), image.d(), image.a(), corner(cover))
                    thumbnail?.b() != null -> SpoilerPreview.show(cover, thumbnail.b(), thumbnail.d(), thumbnail.a(), corner(cover))
                    else -> SpoilerPreview.show(cover, null, null, null, 0f)
                }
            },
        )
    }

    private fun corner(view: View): Float = ThemeUi.dp(view.context, CORNER_DP).toFloat()

    private fun round(cover: View) {
        // Already rounded, or not the plain color Discord gives it.
        val plain = cover.background as? ColorDrawable ?: return
        cover.background = GradientDrawable().apply {
            setColor(plain.color)
            cornerRadius = corner(cover)
        }
    }

    override fun stop(context: Context) {}

    private companion object {
        /** The corners of the image cards (InlineMediaView's and the embed image's cardCornerRadius). */
        const val CORNER_DP = 8
    }
}
