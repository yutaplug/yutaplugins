package com.github.yutaplug.fixes.compactmessages

import android.graphics.Canvas
import android.graphics.Paint
import android.text.Layout
import android.text.Spannable
import android.text.Spanned
import android.text.TextDirectionHeuristics
import android.text.TextUtils
import android.text.style.LeadingMarginSpan
import android.text.style.LineBackgroundSpan
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
import androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET
import com.aliucord.Utils
import com.discord.models.message.Message
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.emptytext.EmptyTextGapFix
import com.github.yutaplug.fixes.forwardlook.ForwardLook

/**
 * One message row of the chat in its compact look.
 *
 * Discord's header (the name with its role icon, tags and badges) stays one view, so everything other fixes and
 * plugins do to it keeps working. It lies over the start of the text, whose first line is indented by the header's width
 * ([Indent]), the way Discord itself draws the line above a reply. The header gets its own line instead when that can't
 * look right: little room left beside a long name, a text that starts with a quote or a code block, or one written in
 * the other direction. It always gets one with [CompactStyle.textBelow], and for a forward in its newer look, whose
 * "Forwarded" line comes between the two and whose text [com.github.yutaplug.fixes.forwardlook.ForwardLookFix] places.
 *
 * Kept as the row's tag and layout listener, so it's freed with the row.
 */
internal class CompactRow private constructor(
    private val row: ConstraintLayout,
    private val style: CompactStyle,
) : View.OnLayoutChangeListener {
    private val header = row.findViewById<ConstraintLayout>(headerId)
    private val name = row.findViewById<TextView>(nameId)
    private val text = row.findViewById<TextView>(textId)
    private val time = row.findViewById<TextView>(timeId)
    private val avatar = row.findViewById<View>(avatarId)
    private val roleIcon: View? = row.findViewById(roleIconId)

    /** The picture's frame, which Aliucord's Decorations adds on top of it. */
    private val decoration = findDecoration()

    /** The server tag Aliucord's Decorations adds after the name. */
    private val serverTag = findServerTag(header)

    /** Whether the picture is in the time's column, before the line where messages start. */
    private val avatarLeft = style.avatarsLeft && CompactTime.leavesRoom(time)

    private val indent = Indent()
    private var inline = false
    private var checkPosted = false

    /** The row width [place] last worked with. */
    private var placedWidth = 0

    private val check = Runnable {
        checkPosted = false
        if (inline && header.width > 0) place(header.width, row.width)
    }

    // region once, when the row is made

    private fun convert() {
        val context = row.context
        row.setPaddingRelative(row.paddingStart, ThemeUi.dp(context, 2), row.paddingEnd, 0)
        row.clipToPadding = false

        convertHeader()
        val timeParams = CompactTime.move(time, row, avatarLeft)
        timeParams.topToTop = headerId
        time.layoutParams = timeParams
        convertAvatar()
        convertReply()

        row.findViewById<View>(spineId)?.let {
            val params = it.layoutParams as ConstraintLayout.LayoutParams
            // From under the time instead of the picture, unless the picture is there too.
            params.topToBottom = if (avatarLeft) avatarId else timeId
            it.layoutParams = params
        }
        val textParams = text.layoutParams as ConstraintLayout.LayoutParams
        textParams.topMargin = 0
        text.layoutParams = textParams
        // Over the text, or the text would get the taps meant for the name.
        header.bringToFront()
    }

    private fun convertHeader() {
        // The time ends the header's chain of views; whatever ended at it ends at the header now.
        var i = 0
        while (i < header.childCount) {
            val view = header.getChildAt(i++)
            val params = view.layoutParams as? ConstraintLayout.LayoutParams ?: continue
            if (view === time || params.endToStart != timeId) continue
            params.endToStart = UNSET
            params.endToEnd = PARENT_ID
            view.layoutParams = params
        }
        header.setPadding(0, 0, 0, 0)
        val params = header.layoutParams as ConstraintLayout.LayoutParams
        params.width = ViewGroup.LayoutParams.WRAP_CONTENT
        params.constrainedWidth = true
        params.horizontalBias = 0f
        params.topToTop = UNSET
        params.topToBottom = replyId
        if (style.avatars && !avatarLeft) {
            params.marginStart = ThemeUi.dp(row.context, CompactTime.PICTURE_DP + CompactTime.PICTURE_GAP_DP)
        }
        header.layoutParams = params
        // One size on one line.
        name.setTextSize(TypedValue.COMPLEX_UNIT_PX, text.textSize)
    }

    private fun convertAvatar() {
        if (!style.avatars) {
            avatar.visibility = View.GONE
            return
        }
        avatar.setPadding(0, 0, 0, 0)
        setAtStart(avatar, CompactTime.PICTURE_DP, 0)
        decoration?.let {
            setAtStart(it, CompactTime.PICTURE_DP + 2 * FRAME_DP, FRAME_DP)
            if (avatarLeft) return
            it.translationX = ThemeUi.dp(row.context, FRAME_DP) * if (row.layoutDirection == View.LAYOUT_DIRECTION_RTL) 1f else -1f
        }
    }

    /**
     * Where messages start or right before it, on the header's line ([align] centers it on the name). [overhang] is how
     * far it reaches past the picture's place.
     */
    private fun setAtStart(view: View, sizeDp: Int, overhang: Int) {
        val size = ThemeUi.dp(row.context, sizeDp)
        val params = ConstraintLayout.LayoutParams(size, size)
        if (avatarLeft) {
            params.endToStart = guidelineId
            params.marginEnd = ThemeUi.dp(row.context, CompactTime.PICTURE_GAP_DP - overhang)
        } else {
            params.startToStart = guidelineId
        }
        params.topToTop = headerId
        view.layoutParams = params
    }

    private fun convertReply() {
        val line = row.findViewById<View>(replyId) ?: return
        val params = line.layoutParams as ConstraintLayout.LayoutParams
        params.bottomToTop = UNSET
        params.leftToLeft = guidelineId
        params.topMargin = ThemeUi.dp(row.context, 2)
        params.bottomMargin = 0
        line.layoutParams = params
        row.findViewById<TextView>(replyTextId)?.maxLines = 1
        // Without a size, not hidden: Discord shows it again for each reply, and starts the text after what's before it.
        if (!style.avatars) row.findViewById<View>(replyAvatarId)?.let { it.layoutParams = LinearLayout.LayoutParams(0, 0) }
        if (!style.serverTags) {
            findServerTag(row.findViewById(replyLeadingId))?.let { it.layoutParams = LinearLayout.LayoutParams(0, 0) }
        }
    }

    /** Aliucord gives its tags ids of its own, so they're known by their class. */
    private fun findServerTag(parent: ViewGroup?): View? {
        var i = 0
        while (parent != null && i < parent.childCount) {
            val view = parent.getChildAt(i++)
            if (view.javaClass.name.endsWith(".GuildTagView")) return view
        }
        return null
    }

    /** Made to lie on the picture, so it's the view placed at the picture's own corner. */
    private fun findDecoration(): View? {
        var i = 0
        while (i < row.childCount) {
            val view = row.getChildAt(i++)
            val params = view.layoutParams as? ConstraintLayout.LayoutParams ?: continue
            if (view !== avatar && params.startToStart == avatarId && params.topToTop == avatarId) return view
        }
        return null
    }

    // endregion

    /** After everything else filled the row in. [listWidth] is 0 when the list isn't laid out yet. */
    fun show(message: Message, hasTime: Boolean, listWidth: Int) {
        CompactTime.show(time, message)
        // Never gone: the bar of a thread starts under it.
        time.visibility = if (hasTime) View.VISIBLE else View.INVISIBLE
        // Discord shows it again for each message whose author has one.
        if (!style.roleIcons) roleIcon?.visibility = View.GONE
        // Shown again by Aliucord for each message whose author has one.
        if (!style.avatars) decoration?.visibility = View.GONE
        if (!style.serverTags) serverTag?.visibility = View.GONE

        if (ForwardLook.applies(message)) {
            inline = false
            return
        }
        if (text.visibility == View.VISIBLE && EmptyTextGapFix.onlyInvisible(text.text)) text.visibility = View.GONE
        val width = if (listWidth > 0) listWidth else row.resources.displayMetrics.widthPixels
        header.measure(
            View.MeasureSpec.makeMeasureSpec(Math.max(0, roomFor(header, width)), View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        // Measured outside the list's own layout pass, so it's asked for again.
        header.requestLayout()
        place(header.measuredWidth, width)
    }

    /** How wide [view] can be, from where messages start to its end margin. */
    private fun roomFor(view: View, rowWidth: Int): Int {
        val params = view.layoutParams as ViewGroup.MarginLayoutParams
        return rowWidth - row.resources.getDimensionPixelSize(guidelineSizeId) - row.paddingStart - row.paddingEnd -
            params.marginStart - params.marginEnd
    }

    private fun place(headerWidth: Int, rowWidth: Int) {
        placedWidth = rowWidth
        val content = text.text
        val start = headerWidth + (header.layoutParams as ViewGroup.MarginLayoutParams).marginStart + ThemeUi.dp(row.context, GAP_DP)
        inline = !style.textBelow && text.visibility == View.VISIBLE && content is Spannable && content.isNotEmpty() &&
            roomFor(text, rowWidth) - start >= ThemeUi.dp(row.context, MIN_ROOM_DP) &&
            !startsWithBlock(content) && isInRowDirection(content)

        val params = text.layoutParams as ConstraintLayout.LayoutParams
        val top = if (inline) headerId else UNSET
        val below = if (inline) UNSET else headerId
        // Compared with what's there, not with the last look: a forward's text is placed by its own fix.
        if (params.topToTop != top || params.topToBottom != below) {
            params.topToTop = top
            params.topToBottom = below
            text.layoutParams = params
        }

        if (inline) {
            indent.width = start
            // Only the first paragraph: every one the span touches gets its first line indented.
            val lineEnd = TextUtils.indexOf(content, '\n')
            (content as Spannable).setSpan(
                indent,
                0,
                if (lineEnd < 0) content.length else lineEnd + 1,
                Spanned.SPAN_INCLUSIVE_EXCLUSIVE,
            )
            layOutAgain()
        } else if (content is Spannable && content.getSpanStart(indent) >= 0) {
            content.removeSpan(indent)
            layOutAgain()
        }
    }

    /**
     * A text view doesn't lay its lines out again for a new indent, only when a setting like this one changes. Setting
     * the text again would do it too, but stops its emojis.
     */
    private fun layOutAgain() {
        val padded = text.includeFontPadding
        text.includeFontPadding = !padded
        text.includeFontPadding = padded
    }

    /** Quotes and code blocks draw beside or behind their whole lines, the name included. */
    private fun startsWithBlock(content: Spannable): Boolean {
        for (span in content.getSpans(0, 1, LeadingMarginSpan::class.java)) if (span !== indent) return true
        return content.getSpans(0, 1, LineBackgroundSpan::class.java).isNotEmpty()
    }

    /** An Arabic message in an English app (or the other way round) starts at the side the name isn't on. */
    private fun isInRowDirection(content: CharSequence): Boolean {
        val rowIsRtl = row.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val direction = if (rowIsRtl) TextDirectionHeuristics.FIRSTSTRONG_RTL else TextDirectionHeuristics.FIRSTSTRONG_LTR
        return direction.isRtl(content, 0, content.length) == rowIsRtl
    }

    override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
        align()
        if (!inline || checkPosted) return
        val start = header.width + (header.layoutParams as ViewGroup.MarginLayoutParams).marginStart + ThemeUi.dp(row.context, GAP_DP)
        val content = text.text
        // The header changed after the row was filled in (a name's font was downloaded), another plugin set the text
        // again, or the window has another width.
        if (start == indent.width && r - l == placedWidth && (content as? Spannable)?.getSpanStart(indent) == 0) return
        checkPosted = true
        // Not from inside the layout pass: a layout asked for while the list lays out its rows can be dropped.
        row.post(check)
    }

    /** Puts everything of the first line on the text's baseline, which big emojis or other fonts move. */
    private fun align() {
        val nameTop = header.top + name.top
        val shift = if (inline) text.top + text.baseline - nameTop - name.baseline else 0
        header.translationY = shift.toFloat()
        time.translationY = (nameTop + shift + name.baseline - time.top - time.baseline).toFloat()
        if (!style.avatars) return
        val middle = nameTop + shift + name.height / 2
        val shifted = (middle - avatar.height / 2 - avatar.top).toFloat()
        if (avatar.translationY != shifted) {
            avatar.translationY = shifted
            // Device status's ring around it is drawn by the row.
            row.invalidate()
        }
        decoration?.let { it.translationY = (middle - it.height / 2 - it.top).toFloat() }
    }

    /** The room the header takes at the start of the text's first line. */
    private class Indent : LeadingMarginSpan {
        var width = 0

        override fun getLeadingMargin(first: Boolean): Int = if (first) width else 0

        override fun drawLeadingMargin(
            canvas: Canvas,
            paint: Paint,
            x: Int,
            dir: Int,
            top: Int,
            baseline: Int,
            bottom: Int,
            text: CharSequence,
            start: Int,
            end: Int,
            first: Boolean,
            layout: Layout,
        ) {
            // Nothing: the header is there.
        }
    }

    companion object {
        /** How far a picture's frame reaches past it. */
        private const val FRAME_DP = 2

        /** Between the name and the text. */
        private const val GAP_DP = 6

        /** The least room beside the name for the text to start there. */
        private const val MIN_ROOM_DP = 96

        /** A view tag key has to be a resource id: this one names a view on the Nitro page. */
        val tagKey by lazy { Utils.getResId("view_premium_marketing_marketing_subtitle", "id") }

        private val headerId by lazy { Utils.getResId("chat_list_adapter_item_text_header", "id") }
        private val nameId by lazy { Utils.getResId("chat_list_adapter_item_text_name", "id") }
        private val textId by lazy { Utils.getResId("chat_list_adapter_item_text", "id") }
        private val timeId by lazy { Utils.getResId("chat_list_adapter_item_text_timestamp", "id") }
        private val avatarId by lazy { Utils.getResId("chat_list_adapter_item_text_avatar", "id") }
        private val roleIconId by lazy { Utils.getResId("chat_list_adapter_item_text_role_icon", "id") }
        private val spineId by lazy { Utils.getResId("chat_list_adapter_item_thread_embed_spine", "id") }
        private val replyId by lazy { Utils.getResId("chat_list_adapter_item_text_decorator", "id") }
        private val replyAvatarId by lazy { Utils.getResId("chat_list_adapter_item_text_decorator_avatar", "id") }
        private val replyLeadingId by lazy { Utils.getResId("chat_list_adapter_item_reply_leading_views", "id") }
        private val replyTextId by lazy { Utils.getResId("chat_list_adapter_item_text_reply_content", "id") }
        private val guidelineId by lazy { Utils.getResId("uikit_chat_guideline", "id") }
        private val guidelineSizeId by lazy { Utils.getResId("uikit_guideline_chat", "dimen") }

        fun of(row: View): CompactRow? = if (tagKey == 0) null else row.getTag(tagKey) as? CompactRow

        fun make(row: ConstraintLayout, style: CompactStyle) {
            if (tagKey == 0) return
            for (id in intArrayOf(headerId, nameId, textId, timeId, avatarId)) if (row.findViewById<View>(id) == null) return
            val compact = CompactRow(row, style)
            compact.convert()
            row.setTag(tagKey, compact)
            row.addOnLayoutChangeListener(compact)
        }
    }
}
