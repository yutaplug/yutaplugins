package com.github.yutaplug.fixes.embedplayer

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.constraintlayout.widget.ConstraintLayout
import com.aliucord.Utils
import com.discord.api.message.embed.EmbedType
import com.discord.utilities.embed.EmbedResourceUtils
import com.discord.utilities.images.MGImages
import com.discord.widgets.chat.list.InlineMediaView
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.ThemeUi
import com.google.android.material.card.MaterialCardView

/**
 * What Play embeds put in one of the chat's embed rows, which are used again for other embeds. Kept in a tag of the
 * row's card, so it's gone with the row.
 */
internal class EmbedRow(private val card: MaterialCardView) {
    /** The embed shown now. */
    var key = ""

    val inside: View = card.getChildAt(0)
    val content: ConstraintLayout = card.findViewById(Utils.getResId("chat_list_item_embed_content", "id"))
    val pictureBox: FrameLayout = card.findViewById(Utils.getResId("embed_image_container", "id"))
    val picture: SimpleDraweeView = card.findViewById(Utils.getResId("chat_list_item_embed_image", "id"))
    val playIcon: ImageView = card.findViewById(Utils.getResId("chat_list_item_embed_image_icons", "id"))
    val thumbnail: View = card.findViewById(Utils.getResId("chat_list_item_embed_image_thumbnail", "id"))
    val inline: InlineMediaView = card.findViewById(Utils.getResId("embed_inline_media", "id"))

    /** The site's player, or Discord's own for a video file, while there's one. */
    var player: View? = null
        private set
    var bar: SongBar? = null
        private set

    /** Whether [player] takes the whole card's place, and how the card looked before. */
    private var whole = false
    private var cardColor: ColorStateList? = null
    private var cardLine = 0

    /** Whether the play icon was given a tap of its own. */
    private var iconTaken = false

    /** The part of the embed its video is shown in: Discord uses another view for an embed without any text. */
    val videoBox: FrameLayout get() = if (inline.visibility == View.VISIBLE) inline else pictureBox

    fun put(view: View, wholeCard: Boolean, width: Int, height: Int) {
        removePlayer()
        player = view
        whole = wholeCard
        if (wholeCard) {
            cardColor = card.cardBackgroundColor
            cardLine = card.strokeWidth
            hideCard()
            card.addView(view, FrameLayout.LayoutParams(width, height))
        } else {
            // The picture's size, never "as big as the box": the box takes its own height from what's in it, so the
            // player ended up only as high as its buttons.
            val place = (if (videoBox === inline) inline else picture).layoutParams
            videoBox.addView(view, FrameLayout.LayoutParams(place.width, place.height))
            // The player has its own button. Discord only sets whether this one is there.
            iconAlpha = playIcon.alpha
            playIcon.alpha = 0f
        }
    }

    private var iconAlpha = 1f

    /** The width inside the embed's padding, of an embed that's [room] wide. */
    fun widthIn(room: Int): Int = room - content.paddingLeft - content.paddingRight - ThemeUi.dp(card.context, 3)

    /** Discord makes big pictures as wide as the whole embed, and their right side is cut off by its padding. */
    fun fitPicture(room: Int) {
        val most = widthIn(room)
        val params = picture.layoutParams
        if (most <= 0 || params.width <= most) return
        params.height = Math.round(params.height * (most.toFloat() / params.width))
        params.width = most
        picture.layoutParams = params
    }

    /** Discord drew the row again, and with that the card. */
    fun drawnAgain() {
        if (player == null || !whole) return
        cardColor = card.cardBackgroundColor
        cardLine = card.strokeWidth
        hideCard()
    }

    private fun hideCard() {
        inside.visibility = View.GONE
        card.setCardBackgroundColor(0)
        card.strokeWidth = 0
    }

    fun removePlayer() {
        val view = player ?: return
        player = null
        (view.parent as? ViewGroup)?.removeView(view)
        if (whole) {
            whole = false
            inside.visibility = View.VISIBLE
            card.setCardBackgroundColor(cardColor)
            card.strokeWidth = cardLine
        } else {
            playIcon.alpha = iconAlpha
        }
    }

    fun showBar(bar: SongBar) {
        if (this.bar != null) return
        val place = ConstraintLayout.LayoutParams(-2, -2)
        place.topToBottom = Utils.getResId("chat_list_item_embed_footer_text", "id")
        place.startToStart = ConstraintLayout.LayoutParams.PARENT_ID
        place.endToEnd = ConstraintLayout.LayoutParams.PARENT_ID
        place.horizontalBias = 0f
        place.constrainedWidth = true
        place.topMargin = ThemeUi.dp(card.context, 4)
        content.addView(bar, place)
        this.bar = bar
    }

    private fun removeBar() {
        bar?.let { content.removeView(it) }
        bar = null
    }

    fun takeIcon(onClick: View.OnClickListener) {
        iconTaken = true
        playIcon.setOnClickListener(onClick)
    }

    private var cover: View? = null

    /**
     * Takes the taps on [inline], which gives its play button Discord's own action again whenever it comes on screen.
     */
    fun coverInline(onClick: View.OnClickListener) {
        val view = cover ?: View(card.context).also {
            inline.addView(it, FrameLayout.LayoutParams(-1, -1))
            cover = it
        }
        view.setOnClickListener(onClick)
    }

    /** Discord sets everything else again itself for each embed, but never touches these. */
    fun giveBack() {
        removePlayer()
        removeBar()
        cover?.let { inline.removeView(it) }
        cover = null
        if (iconTaken) {
            iconTaken = false
            playIcon.setOnClickListener(null)
            playIcon.isClickable = false
            // A song's shows whether it plays.
            playIcon.setImageResource(Utils.getResId("ic_play_arrow_24dp", "drawable"))
        }
    }

    /**
     * Shows a video's still where Discord shows nothing: an embed with a video but no picture. False when the video's
     * size isn't known.
     */
    fun showStill(video: String, width: Int, height: Int, room: Int): Boolean {
        if (width <= 0 || height <= 0) return false
        val size = sizeOf(width, height, room)
        picture.layoutParams = picture.layoutParams.apply {
            this.width = size.first
            this.height = size.second
        }
        picture.visibility = View.VISIBLE
        pictureBox.visibility = View.VISIBLE
        MGImages.setImage(picture, VideoViewer.stillOf(video))
        return true
    }

    fun sizeOf(width: Int, height: Int, room: Int): Pair<Int, Int> =
        EmbedResourceUtils.INSTANCE.calculateScaledSize(width, height, room, room, card.resources, room / 2)

    /**
     * Discord's own player for video files, the one attachments have, already playing [video]. Null when it can't be
     * made.
     */
    fun discordPlayer(video: String, width: Int, height: Int): InlineMediaView? {
        val holder = FrameLayout(card.context)
        LayoutInflater.from(card.context).inflate(Utils.getResId("widget_chat_list_adapter_item_attachment", "layout"), holder, true)
        val view = holder.findViewById<InlineMediaView>(Utils.getResId("chat_list_item_attachment_inline_media", "id")) ?: return null
        (view.parent as ViewGroup).removeView(view)
        view.visibility = View.VISIBLE
        view.radius = ThemeUi.dp(card.context, 8).toFloat()
        // It resizes the params it already has.
        view.layoutParams = FrameLayout.LayoutParams(width, height)
        view.findViewById<SimpleDraweeView>(Utils.getResId("inline_media_image_preview", "id"))
            ?.let { MGImages.setImage(it, VideoViewer.stillOf(video)) }
        featureTag.set(view, FEATURE)
        showVideo.invoke(view, null, video, EmbedType.VIDEO, width, height, FEATURE, false)
        return view
    }

    companion object {
        private const val FEATURE = "FixesPlayEmbeds"

        private val featureTag by lazy { InlineMediaView::class.java.getDeclaredField("featureTag").apply { isAccessible = true } }

        private val showVideo by lazy {
            InlineMediaView::class.java.getDeclaredMethod(
                "diffViewParamsAndUpdateEmbed",
                com.discord.embed.RenderableEmbedMedia::class.java,
                String::class.java,
                EmbedType::class.java,
                Int::class.javaObjectType,
                Int::class.javaObjectType,
                String::class.java,
                Boolean::class.javaPrimitiveType,
            ).apply { isAccessible = true }
        }
    }
}
