package com.github.yutaplug.fixes.mediagroups

import android.content.Context
import android.graphics.Color
import android.graphics.Outline
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import com.aliucord.Utils
import com.discord.api.message.attachment.MessageAttachment
import com.discord.api.message.attachment.MessageAttachmentType
import com.discord.api.message.embed.EmbedType
import com.discord.stores.StoreStream
import com.discord.models.message.Message
import com.discord.stores.StoreMessageState
import com.discord.utilities.embed.EmbedResourceUtils
import com.discord.utilities.images.MGImages
import com.discord.widgets.media.WidgetMedia
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.datasaver.DataSaver
import com.github.yutaplug.fixes.datasaver.HeldPicture
import com.github.yutaplug.fixes.logs.ImageLoadLog
import com.github.yutaplug.fixes.mediadownload.DownloadButton
import com.github.yutaplug.fixes.mediadownload.MediaKind
import b.f.g.e.s as CenterCrop

/** A message's media, in the message's order, with what the grid and the viewer need about each. */
internal class MediaItem(private val messageId: Long, val attachment: MessageAttachment, val embedIndex: Int) : Viewable {
    override val isVideo get() = attachment.e() == MessageAttachmentType.VIDEO
    val isSpoiler get() = attachment.h()

    /** Whether its spoiler was opened, in the chat when the viewer was or in the viewer since. */
    var isRevealed = false

    override val isCovered get() = isSpoiler && !isRevealed

    override fun uncover() {
        if (!isCovered) return
        isRevealed = true
        StoreStream.getMessageState().revealSpoilerEmbed(messageId, embedIndex)
    }

    override fun thumbs(size: Int): List<String> {
        val preview = EmbedResourceUtils.INSTANCE.createRenderableEmbedMediaFromAttachment(attachment).a
        return EmbedResourceUtils.INSTANCE.getPreviewUrls(preview, size, size, false)
    }

    override fun open(context: Context) {
        (WidgetMedia::class.java.getField("Companion").get(null) as WidgetMedia.Companion).launch(context, attachment)
    }
}

/** A tile's picture. [whenShown] runs when its screen comes back, like after closing the viewer. */
private class TilePicture(context: Context) : SimpleDraweeView(context) {
    var whenShown: (() -> Unit)? = null

    override fun onVisibilityChanged(changed: View, visibility: Int) {
        super.onVisibilityChanged(changed, visibility)
        if (visibility == View.VISIBLE) whenShown?.invoke()
    }
}

/** How a message's media are found, laid out and drawn as one grid, like newer Discord. */
internal object MediaGrid {
    /** The grid view's tag, for fixes that look for it in an attachment's row (Highlighting). */
    const val TAG = "fixesMediaGrid"

    /** The images and videos Discord would show inline (they need their size), with their spoiler index (from 0, as Discord counts). */
    fun mediaOf(message: Message): List<MediaItem> {
        val attachments = message.attachments ?: return emptyList()
        val media = ArrayList<MediaItem>()
        var next = 0
        for (attachment in attachments) {
            val position = next++
            val type = attachment.e()
            if (type != MessageAttachmentType.IMAGE && type != MessageAttachmentType.VIDEO) continue
            if ((attachment.g() ?: 0) <= 0 || (attachment.b() ?: 0) <= 0) continue
            media.add(MediaItem(message.id, attachment, position))
        }
        return media
    }

    fun isHidden(item: MediaItem, state: StoreMessageState.State?): Boolean =
        item.isSpoiler && state?.visibleSpoilerEmbedMap?.containsKey(item.embedIndex) != true

    /**
     * Rows of tiles, newer Discord's way: 2 side by side; 3 as one big on the left and two stacked on the right; then
     * rows of two and three, with a single wide one on top when the count needs it.
     */
    private fun rowsFor(count: Int): IntArray = when (count) {
        2 -> intArrayOf(2)
        4 -> intArrayOf(2, 2)
        5 -> intArrayOf(2, 3)
        6 -> intArrayOf(3, 3)
        7 -> intArrayOf(1, 3, 3)
        8 -> intArrayOf(2, 3, 3)
        9 -> intArrayOf(3, 3, 3)
        else -> {
            // 10 and beyond: one wide tile, then rows of three (the last row takes what's left).
            val rows = ArrayList<Int>()
            var left = count
            if (left % 3 == 1) {
                rows.add(1)
                left--
            } else if (left % 3 == 2) {
                rows.add(2)
                left -= 2
            }
            while (left > 0) {
                rows.add(3)
                left -= 3
            }
            rows.toIntArray()
        }
    }

    /**
     * Fills [grid] with a tile per item, [width] wide, and returns its height. [onTap] gets the tapped item's position,
     * [onHold] a long press anywhere.
     */
    fun draw(
        grid: FrameLayout,
        items: List<MediaItem>,
        state: StoreMessageState.State?,
        width: Int,
        onTap: (Int) -> Unit,
        onHold: () -> Unit,
    ): Int {
        val context = grid.context
        grid.removeAllViews()
        val gap = ThemeUi.dp(context, 4)
        val radius = ThemeUi.dp(context, 8).toFloat()
        grid.clipToOutline = true
        grid.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, radius)
        }

        if (items.size == 3) {
            // One big tile on the left (two thirds), two stacked on the right.
            val big = (width - gap) * 2 / 3
            val small = width - gap - big
            val height = big
            val half = (height - gap) / 2
            addTile(grid, items, 0, state, 0, 0, big, height, onTap, onHold)
            addTile(grid, items, 1, state, big + gap, 0, small, half, onTap, onHold)
            addTile(grid, items, 2, state, big + gap, half + gap, small, height - half - gap, onTap, onHold)
            return height
        }

        var top = 0
        var index = 0
        for (inRow in rowsFor(items.size)) {
            val tileWidth = (width - gap * (inRow - 1)) / inRow
            // Squares, except a single tile across the whole width, which is half as tall.
            val rowHeight = if (inRow == 1) width / 2 else tileWidth
            var left = 0
            var column = 0
            while (column < inRow && index < items.size) {
                // The last tile in a row takes the pixels left over from rounding.
                val w = if (column == inRow - 1) width - left else tileWidth
                addTile(grid, items, index, state, left, top, w, rowHeight, onTap, onHold)
                left += w + gap
                column++
                index++
            }
            top += rowHeight + gap
        }
        return top - gap
    }

    private fun addTile(
        grid: FrameLayout,
        items: List<MediaItem>,
        index: Int,
        state: StoreMessageState.State?,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        onTap: (Int) -> Unit,
        onHold: () -> Unit,
    ) {
        val context = grid.context
        val item = items[index]
        val tile = FrameLayout(context)
        tile.setBackgroundColor(ThemeUi.color(context, "colorBackgroundSecondary", Color.DKGRAY))

        val image = TilePicture(context)
        MGImages.setScaleType(image, CenterCrop.l)
        tile.addView(image, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val hidden = isHidden(item, state)
        if (!hidden) {
            val preview = EmbedResourceUtils.INSTANCE.createRenderableEmbedMediaFromAttachment(item.attachment).a
            // A GIF plays, like Discord's own attachments, when "Automatically play GIFs" is on: its animated original
            // instead of a still frame. Videos show a still with the play button.
            val play = !item.isVideo && EmbedResourceUtils.INSTANCE.isAnimated(EmbedType.IMAGE, preview) && autoplayGifs()
            val urls = EmbedResourceUtils.INSTANCE.getPreviewUrls(preview, w, h, play)
            // Watched like Discord's own chat previews, for the image load log.
            val load = {
                MGImages.setImage(image, urls, w, h, play, null, MGImages.AlwaysUpdateChangeDetector.INSTANCE, ImageLoadLog.watcher("media group tile", urls))
            }
            if (DataSaver.holds(preview)) {
                HeldPicture.prepare(image)
                // Discord's own previews load again too when the viewer it was opened in closes.
                image.whenShown = {
                    if (!DataSaver.holds(preview)) {
                        image.whenShown = null
                        load()
                    }
                }
            }
            load()
        }

        if (item.isVideo && !hidden) tile.addView(playBadge(context), FrameLayout.LayoutParams(ThemeUi.dp(context, 40), ThemeUi.dp(context, 40), Gravity.CENTER))
        if (hidden) spoilerCover(context)?.let { tile.addView(it, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)) }

        if (!hidden) {
            val name = item.attachment.a()
            DownloadButton.show(tile, MediaKind.ofFile(name, item.isVideo), item.attachment.f(), name, w, h)
        }

        tile.setOnClickListener { onTap(index) }
        tile.setOnLongClickListener {
            onHold()
            true
        }
        tile.contentDescription = item.attachment.a()
        grid.addView(tile, FrameLayout.LayoutParams(w, h).apply {
            leftMargin = x
            topMargin = y
        })
    }

    private fun autoplayGifs(): Boolean = try {
        StoreStream.getUserSettings().isAutoPlayGifsEnabled
    } catch (_: Throwable) {
        true
    }

    /** The play button over a video, with room for its icon at 40dp. */
    fun playBadge(context: Context): View = ImageView(context).apply {
        setBackgroundResource(Utils.getResId("drawable_circle_black", "drawable"))
        background?.mutate()?.alpha = 160
        setImageResource(Utils.getResId("ic_play_arrow_24dp", "drawable"))
        setColorFilter(Color.WHITE)
        val pad = ThemeUi.dp(context, 8)
        setPadding(pad, pad, pad, pad)
    }

    /** Discord's own spoiler cover from the attachment row: its background and SPOILER label. */
    fun spoilerCover(context: Context): View? {
        val row = LayoutInflater.from(context).inflate(Utils.getResId("widget_chat_list_adapter_item_attachment", "layout"), null) as ViewGroup
        val cover = row.findViewById<View>(Utils.getResId("chat_list_item_attachment_spoiler", "id")) ?: return null
        (cover.parent as ViewGroup).removeView(cover)
        cover.visibility = View.VISIBLE
        cover.isClickable = false
        cover.elevation = 0f
        return cover
    }
}
