package com.github.yutaplug.fixes.spoilercorners

import android.content.Context
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import androidx.constraintlayout.widget.ConstraintLayout
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemAttachment
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemEmbed
import com.discord.widgets.chat.list.entries.AttachmentEntry
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.discord.widgets.chat.list.entries.EmbedEntry
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.ThemeUi
import java.util.WeakHashMap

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
                val row = (call.thisObject as WidgetChatListAdapterItemAttachment).itemView
                val cover = row.findViewById<ViewGroup>(attachmentCover) ?: return@Hook
                round(cover)
                val attachment = (call.args[1] as? AttachmentEntry)?.attachment
                // Only pictures and videos have a size; a spoilered file has nothing to show.
                val media = attachment?.takeIf { it.g() != null }
                fitCover(cover, row.findViewById<View>(inlineMedia)?.takeIf { media != null && it.visibility == View.VISIBLE })
                if (!blur) return@Hook SpoilerPreview.hide(cover)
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
        // Discord raises the cover over the image with an elevation, which also casts a shadow around it, darkest
        // along the bottom: on a small image it looked like the blur spilled out past the picture. Without an outline
        // it casts none, and still draws above the image.
        cover.outlineProvider = null
        // Once per cover, like the background: its SPOILER label fits small images.
        if (labelled.put(cover, true) == null) cover.addOnLayoutChangeListener(fitLabel)
    }

    /** Covers given [fitLabel], to take it off when the fix stops. */
    private val labelled = WeakHashMap<View, Boolean>()

    /**
     * Keeps the SPOILER label on one line, its text made smaller when the cover is narrower than the label: with the
     * cover as small as a small image, the label broke into "S / PO". Runs when a cover's size changes.
     */
    private val fitLabel = View.OnLayoutChangeListener { cover, left, _, right, _, oldLeft, _, oldRight, _ ->
        if (right - left == oldRight - oldLeft) return@OnLayoutChangeListener
        val label = labelOf(cover as ViewGroup) ?: return@OnLayoutChangeListener
        val full = labelSize ?: label.textSize.also { labelSize = it }
        label.setSingleLine(true)
        // The room left after the pill's own margins and padding, and the label's width at Discord's size.
        val pill = label.parent as? View
        val pillMargins = (pill?.layoutParams as? ViewGroup.MarginLayoutParams)?.let { it.leftMargin + it.rightMargin } ?: 0
        val room = (right - left) - pillMargins - label.paddingLeft - label.paddingRight - ThemeUi.dp(cover.context, 8)
        // Measured with a copy of its paint at Discord's size, as shown (Discord capitalizes it when drawn).
        val measure = android.graphics.Paint(label.paint).apply { textSize = full }
        val shown = label.transformationMethod?.getTransformation(label.text, label) ?: label.text
        val natural = measure.measureText(shown.toString())
        val least = ThemeUi.dp(cover.context, MIN_LABEL_DP).toFloat()
        val size = if (natural <= room || natural <= 0f) full else Math.max(least, full * room / natural)
        if (label.textSize != size) {
            label.setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
            // Changed during a layout pass: measured again on the next frame.
            cover.post { cover.requestLayout() }
        }
    }

    /** Discord's size for the SPOILER label, read before this makes any smaller. */
    private var labelSize: Float? = null

    /** The SPOILER label: the text inside the cover's pill (the blurred copy is an image, not a TextView). */
    private fun labelOf(cover: ViewGroup): TextView? {
        var i = 0
        while (i < cover.childCount) {
            val child = cover.getChildAt(i++)
            if (child is TextView) return child
            if (child is ViewGroup && child.childCount > 0) (child.getChildAt(0) as? TextView)?.let { return it }
        }
        return null
    }

    private val inlineMedia by lazy { Utils.getResId("chat_list_item_attachment_inline_media", "id") }

    /** Discord's constraints for the attachment cover (start, end, top, bottom), read before this changes any. */
    private var discordCover: IntArray? = null

    /** Covers this fitted to their image, to give Discord's constraints back when the fix stops. */
    private val fitted = WeakHashMap<View, Boolean>()

    /**
     * Makes an attachment's cover exactly as big as the picture it hides ([media]), or gives it Discord's size back
     * when there's none (a file). Discord stretches the cover from the chat's edge to a barrier that also counts the
     * hidden file card, which spans the whole row, so a small image's cover was far wider than the image, and the
     * blurred copy was stretched to it.
     */
    private fun fitCover(cover: View, media: View?) {
        val params = cover.layoutParams as? ConstraintLayout.LayoutParams ?: return
        val discord = discordCover ?: intArrayOf(params.startToEnd, params.startToStart, params.endToEnd, params.topToTop, params.bottomToBottom)
            .also { discordCover = it }
        val unset = ConstraintLayout.LayoutParams.UNSET
        val wanted = if (media != null) intArrayOf(unset, media.id, media.id, media.id, media.id) else discord
        if (params.startToEnd == wanted[0] && params.startToStart == wanted[1] && params.endToEnd == wanted[2] &&
            params.topToTop == wanted[3] && params.bottomToBottom == wanted[4]
        ) {
            return
        }
        params.startToEnd = wanted[0]
        params.startToStart = wanted[1]
        params.endToEnd = wanted[2]
        params.topToTop = wanted[3]
        params.bottomToBottom = wanted[4]
        cover.layoutParams = params
        if (media != null) fitted[cover] = true else fitted.remove(cover)
    }

    override fun stop(context: Context) {
        for (cover in ArrayList(fitted.keys)) fitCover(cover, null)
        fitted.clear()
        for (cover in ArrayList(labelled.keys)) {
            cover.removeOnLayoutChangeListener(fitLabel)
            labelOf(cover as ViewGroup)?.let { label -> labelSize?.let { label.setTextSize(TypedValue.COMPLEX_UNIT_PX, it) } }
        }
        labelled.clear()
    }

    private companion object {
        /** The corners of the image cards (InlineMediaView's and the embed image's cardCornerRadius). */
        const val CORNER_DP = 8

        /** The smallest the SPOILER label gets on a tiny image. */
        const val MIN_LABEL_DP = 7
    }
}
