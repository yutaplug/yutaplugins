package com.github.yutaplug.fixes.forumtag

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Logger
import com.aliucord.Utils
import com.discord.api.channel.ForumTag
import com.discord.api.message.reaction.MessageReactionEmoji
import com.discord.utilities.textprocessing.node.EmojiNode
import com.discord.utilities.view.text.SimpleDraweeSpanTextView
import com.discord.widgets.forums.ForumPostTagView
import com.discord.widgets.forums.PostTagData
import com.github.yutaplug.fixes.ThemeUi
import com.google.android.flexbox.FlexboxLayout

/**
 * The tag pickers' parts, like newer Discord's: a bold title with a line under it, and the tags as chips that wrap
 * onto more lines. Each chip is 126.21's own forum tag (the one on forum posts), made bigger; a picked one is
 * Discord's blue with white text.
 */
internal object TagChips {
    private val logger = Logger("Fixes/ForumTagFix")

    /** The sheet's title, from Discord's channel and thread sheets, spaced like the sheet's rows. */
    fun title(context: Context, parent: ViewGroup, text: CharSequence): TextView {
        val title = LayoutInflater.from(context)
            .inflate(Utils.getResId("widget_channels_list_item_thread_actions", "layout"), parent, false)
            .findViewById<TextView>(Utils.getResId("channels_list_item_thread_actions_title", "id"))
        (title.parent as? ViewGroup)?.removeView(title)
        title.text = text
        // Out of its header it loses the header's spacing, so it gets the rows' 16dp at the sides here.
        val side = ThemeUi.dp(context, 16)
        title.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { setMargins(side, side, side, 0) }
        return title
    }

    /** A line of small grey text under the title. */
    fun subtitle(context: Context, text: CharSequence): TextView =
        TextView(context, null, 0, com.lytefast.flexinput.R.i.UiKit_TextView_Subtext).apply {
            this.text = text
            val side = ThemeUi.dp(context, 16)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { setMargins(side, ThemeUi.dp(context, 4), side, 0) }
        }

    /**
     * The chips, in the tags' order. [onTap] is told the tag tapped and whether it's picked now, and answers
     * whether that's allowed (a full list refuses more); a refused tap changes nothing.
     *
     * Logs which tags the app has stored for [forumId] and how many were drawn: a picker that misses tags looks the
     * same whether they were never stored or couldn't be drawn.
     */
    fun group(
        context: Context,
        forumId: Long,
        tags: List<ForumTag>,
        picked: Set<Long>,
        onTap: (Long, Boolean) -> Boolean,
    ): FlexboxLayout {
        val side = ThemeUi.dp(context, 16)
        val gap = ThemeUi.dp(context, 8)
        val box = FlexboxLayout(context, null).apply {
            flexWrap = WRAP
            setPadding(side - gap / 2, gap, side - gap / 2, gap)
        }
        val blue = Utils.getResId("brand_new", "color").let { if (it != 0) context.getColor(it) else Color.rgb(0x58, 0x65, 0xF2) }
        for (tag in tags) {
            val id = tag.c()
            val chip = chip(context, tag) ?: continue
            val name = chip.findViewById<TextView>(Utils.getResId("tag_name", "id"))
            val plainColors = name?.textColors
            fun mark(on: Boolean) {
                chip.backgroundTintList = if (on) ColorStateList.valueOf(blue) else null
                if (name != null) {
                    if (on) name.setTextColor(Color.WHITE) else if (plainColors != null) name.setTextColor(plainColors)
                }
                chip.isSelected = on
            }
            mark(id in picked)
            chip.setOnClickListener {
                val on = !chip.isSelected
                if (onTap(id, on)) mark(on)
            }
            box.addView(
                chip,
                FlexboxLayout.LayoutParams(
                    ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
                ).apply { setMargins(gap / 2, gap / 2, gap / 2, gap / 2) },
            )
        }
        logger.info(
            "Tag picker for forum $forumId: ${tags.size} tags stored, ${box.childCount} drawn: " +
                tags.joinToString { "${it.c()} \"${it.d()}\"" },
        )
        return box
    }

    /** A tag as 126.21 shows it on a forum post. */
    fun postTag(context: Context, tag: ForumTag): ForumPostTagView? = try {
        val chip = ForumPostTagView(context)
        configure(chip, tag)
        if (emojiOf(tag) == null) chip.findViewById<View>(Utils.getResId("tag_emoji", "id"))?.visibility = View.GONE
        chip
    } catch (_: Throwable) {
        null
    }

    /**
     * `PostTagData` throws without an emoji, so a tag that has none gets an empty one, like in Discord's own
     * `PostTagData.fromTag`.
     */
    private fun configure(chip: ForumPostTagView, tag: ForumTag) =
        chip.configureTag(PostTagData(emojiOf(tag) ?: MessageReactionEmoji(null, null, false), tag.d()))

    private fun emojiOf(tag: ForumTag): MessageReactionEmoji? {
        val id: String? = tag.a()
        val name: String? = tag.b()
        return if (id == null && name == null) null else MessageReactionEmoji(id, name, false)
    }

    private fun chip(context: Context, tag: ForumTag): ForumPostTagView? = try {
        val chip = ForumPostTagView(context)
        val emoji = emojiOf(tag)
        configure(chip, tag)
        // Bigger than on a post: the size of a row's text, with room around it.
        chip.setPadding(ThemeUi.dp(context, 12), ThemeUi.dp(context, 6), ThemeUi.dp(context, 12), ThemeUi.dp(context, 6))
        chip.gravity = android.view.Gravity.CENTER_VERTICAL
        chip.findViewById<TextView>(Utils.getResId("tag_name", "id"))?.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        val emojiView = chip.findViewById<SimpleDraweeSpanTextView>(Utils.getResId("tag_emoji", "id"))
        if (emoji == null) {
            emojiView?.visibility = View.GONE
        } else if (emojiView != null) {
            renderEmoji(emojiView, emoji, ThemeUi.dp(context, 18))
        }
        chip.isClickable = true
        chip.isFocusable = true
        chip
    } catch (e: Throwable) {
        logger.error("Couldn't draw forum tag ${tag.c()} \"${tag.d()}\"", e)
        null
    }

    /** EmojiNode's renderEmoji at [size]; it's on the Kotlin companion, read by reflection. */
    private fun renderEmoji(view: SimpleDraweeSpanTextView, emoji: MessageReactionEmoji, size: Int) {
        try {
            val companion = EmojiNode::class.java.getField("Companion").get(null) ?: return
            companion.javaClass.getMethod(
                "renderEmoji",
                SimpleDraweeSpanTextView::class.java,
                MessageReactionEmoji::class.java,
                java.lang.Boolean.TYPE,
                Integer.TYPE,
            ).invoke(companion, view, emoji, true, size)
        } catch (_: Throwable) {
            // configureTag already drew it at its own size.
        }
    }

    /** FlexboxLayout's FlexWrap.WRAP. */
    private const val WRAP = 1
}
