package com.github.yutaplug.fixes.channelmedia

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Resources
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.discord.stores.StoreStream
import com.discord.utilities.icon.IconUtils
import com.discord.utilities.images.MGImages
import com.discord.utilities.time.TimeUtils
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.mediagroups.MediaGrid
import com.github.yutaplug.fixes.modernlayout.CardColorsFix
import com.github.yutaplug.fixes.modernlayout.ModernColors
import com.github.yutaplug.fixes.modernlayout.ModernShapes
import com.github.yutaplug.fixes.onboarding.PickRow
import com.github.yutaplug.fixes.squareavatars.AvatarShape
import com.lytefast.flexinput.R
import java.util.Locale
import b.f.g.e.s as CenterCrop

/** What the cells need from their page. */
internal class CellTools(
    private val guildId: Long,
    /** Null in a DM. */
    private val channelName: String?,
    /** Discord's drawable for this kind of channel, or 0. */
    private val channelIcon: Int,
    val icons: Resources?,
    val tap: (Found) -> Unit,
    val hold: (Found) -> Unit,
    val openMessage: (Found) -> Unit,
) {
    fun nameOf(sender: Sender): String {
        val nickname = if (guildId == 0L) null else StoreStream.getGuilds().getMember(guildId, sender.id)?.nick
        return if (nickname.isNullOrEmpty()) sender.name else nickname
    }

    /** Who it's from, and the channel, or in a DM the day. */
    fun placeOf(context: Context, found: Found): String =
        nameOf(found.message.sender) + SEPARATOR + if (channelName == null) dateOf(context, found) else "#$channelName"

    /** The channel alone, or in a DM the day. */
    fun channelOf(context: Context, found: Found): String = channelName ?: dateOf(context, found)

    fun iconOfChannel(context: Context, color: Int): Drawable? = when {
        channelIcon == 0 -> null
        channelIcon == Utils.getResId("ic_channel_text", "drawable") -> PickRow.ownIcon(icons, "new_icon_text", color)
        else -> ContextCompat.getDrawable(context, channelIcon)?.mutate()?.apply { setTint(color) }
    }

    /** A file's size or a link's address, or null when it has neither. */
    fun aboutOf(found: Found): String? = when {
        found.kind == FoundKind.LINK -> found.link
        found.size >= 0 -> sizeOf(found.size)
        else -> null
    }

    private fun sizeOf(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        var size = bytes / 1024.0
        var unit = 0
        while (size >= 1024 && unit < UNITS.size - 1) {
            size /= 1024
            unit++
        }
        return String.format(Locale.getDefault(), "%.2f %s", size, UNITS[unit])
    }

    fun aboutWithDate(context: Context, found: Found): String? {
        val about = aboutOf(found)
        // A DM's second line has the day already.
        if (channelName == null) return about
        val date = dateOf(context, found)
        // An address can be long, and would push the day away.
        return if (about == null || found.kind == FoundKind.LINK) about ?: date else about + SEPARATOR + date
    }

    private fun dateOf(context: Context, found: Found): String =
        TimeUtils.`toReadableTimeString$default`(context, found.message.time, null, 4, null).toString()

    fun listen(cell: View, act: (Found) -> Unit = tap, found: () -> Found?) {
        cell.setOnClickListener { found()?.let(act) }
        cell.setOnLongClickListener {
            found()?.let(hold)
            true
        }
    }

    private companion object {
        const val SEPARATOR = " • "
        val UNITS = arrayOf("KB", "MB", "GB")
    }
}

/** The view of one thing that was found. */
internal abstract class FoundCell(view: View, protected val tools: CellTools) : RecyclerView.ViewHolder(view) {
    protected var found: Found? = null
        private set

    private var wasCovered = false

    /** Whether it still shows a spoiler's cover that's gone. */
    val isOutdated get() = wasCovered && found?.isCovered == false

    protected val context: Context get() = itemView.context

    fun bind(found: Found) {
        this.found = found
        wasCovered = found.isCovered
        itemView.contentDescription = found.title + ", " + tools.nameOf(found.message.sender)
        show(found)
    }

    protected abstract fun show(found: Found)

    protected fun dp(value: Int) = ThemeUi.dp(context, value)
}

/**
 * A picture with rounded corners, and what's drawn over it: a spoiler's cover, or a play button of [badge] dp. The grid
 * has no play buttons (0), like newer Discord's.
 */
@SuppressLint("ViewConstructor")
internal class PreviewBox(context: Context, private val round: Int, badge: Int) : FrameLayout(context) {
    private val image = SimpleDraweeView(context)
    private val play = if (badge == 0) null else MediaGrid.playBadge(context)
    private var cover: View? = null

    init {
        setBackgroundColor(ModernColors.button(context))
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, round.toFloat())
        }
        MGImages.setScaleType(image, CenterCrop.l)
        addView(image, LayoutParams(MATCH, MATCH))
        val size = ThemeUi.dp(context, badge)
        val inner = size / 5
        play?.setPadding(inner, inner, inner, inner)
        if (play != null) addView(play, LayoutParams(size, size, Gravity.CENTER))
    }

    /** Shows [found] in a box of [wide] by [tall] pixels. */
    fun show(found: Found, wide: Int, tall: Int) {
        val covered = found.isCovered
        val link = if (covered) null else found.preview(wide, tall)
        MGImages.setImage(
            image,
            if (link == null) emptyList() else listOf(link),
            wide,
            tall,
            false,
            null,
            MGImages.AlwaysUpdateChangeDetector.INSTANCE,
            null,
        )
        play?.visibility = if (found.isMoving && !covered) VISIBLE else GONE
        if (covered && cover == null) {
            cover = MediaGrid.spoilerCover(context)?.also { addView(it, 1, LayoutParams(MATCH, MATCH)) }
        }
        cover?.visibility = if (covered) VISIBLE else GONE
    }

    private companion object {
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    }
}

private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

private fun title(context: Context, size: Float) = TextView(context, null, 0, R.i.UiKit_TextView_Semibold).apply {
    textSize = size
    maxLines = 1
    ellipsize = TextUtils.TruncateAt.END
    setTextColor(ThemeUi.color(context, "colorHeaderPrimary", Color.WHITE))
}

private fun line(context: Context) = TextView(context, null, 0, R.i.UiKit_TextView_Subtext).apply {
    textSize = 12f
    maxLines = 1
    ellipsize = TextUtils.TruncateAt.END
    setTextColor(ThemeUi.color(context, "colorHeaderSecondary", Color.LTGRAY))
}

/** With a [shadow], it stands out from a picture under it. */
private class Avatar(context: Context, private val size: Int, shadow: Boolean = false) {
    val view = SimpleDraweeView(context)

    init {
        if (shadow) {
            view.elevation = ThemeUi.dp(context, 3).toFloat()
            // Square avatars replaces this with its own shape.
            view.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) = outline.setOval(0, 0, view.width, view.height)
            }
        }
        AvatarShape.applyOrRound(view)
    }

    fun show(sender: Sender) {
        val link = IconUtils.getForUser(sender.id, sender.avatar, sender.discriminator, false, 64)
        MGImages.setImage(view, SmoothAvatars.fit(view.context, link, size), size, size)
    }
}

/** Lights up while it's pressed, on a card's color or on none. */
private fun pressable(context: Context, fill: Int, radius: Int): Drawable {
    fun shape(color: Int) = GradientDrawable().apply {
        cornerRadius = radius.toFloat()
        setColor(color)
    }
    return ModernShapes.pressable(context, shape(fill), shape(Color.WHITE))
}

/** The grid's square: the picture with who sent it in its corner. */
internal class TileCell private constructor(private val frame: Square, tools: CellTools) : FoundCell(frame, tools) {
    private val box = PreviewBox(context, dp(4), 0)
    private val avatar = Avatar(context, dp(24), shadow = true)

    constructor(context: Context, tools: CellTools) : this(Square(context), tools)

    init {
        frame.addView(box, FrameLayout.LayoutParams(MATCH, MATCH))
        val margin = dp(8)
        frame.addView(
            avatar.view,
            FrameLayout.LayoutParams(dp(24), dp(24), Gravity.TOP or Gravity.END).apply { setMargins(margin, margin, margin, margin) },
        )
        frame.foreground = ModernShapes.pressable(context, ColorDrawable(Color.TRANSPARENT), ColorDrawable(Color.WHITE))
        tools.listen(frame) { found }
    }

    override fun show(found: Found) {
        // All tiles have the same size, also before this one was measured.
        val side = Math.max(1, context.resources.displayMetrics.widthPixels / MediaList.tilesAcross(context))
        box.show(found, side, side)
        avatar.show(found.message.sender)
    }

    /** As high as it's wide. */
    private class Square(context: Context) : FrameLayout(context) {
        override fun onMeasure(width: Int, height: Int) = super.onMeasure(width, width)
    }
}

/** The list's picture: large, in its own shape, under who sent it. */
internal class LargeCell private constructor(column: LinearLayout, tools: CellTools) : FoundCell(column, tools) {
    private val avatar = Avatar(context, dp(32))
    private val name = title(context, 14f)
    private val place = line(context)
    private val box = PreviewBox(context, dp(8), 48)

    constructor(context: Context, tools: CellTools) : this(LinearLayout(context), tools)

    init {
        column.orientation = LinearLayout.VERTICAL
        val side = dp(16)
        column.setPadding(side, dp(8), side, dp(8))
        val head = LinearLayout(context)
        head.gravity = Gravity.CENTER_VERTICAL
        head.addView(avatar.view, LinearLayout.LayoutParams(dp(32), dp(32)))
        val texts = LinearLayout(context)
        texts.orientation = LinearLayout.VERTICAL
        texts.addView(name)
        texts.addView(place)
        head.addView(texts, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(12) })
        column.addView(head, LinearLayout.LayoutParams(MATCH, WRAP))
        column.addView(box, LinearLayout.LayoutParams(MATCH, MATCH).apply { topMargin = dp(8) })
        column.background = pressable(context, Color.TRANSPARENT, 0)
        tools.listen(column) { found }
    }

    override fun show(found: Found) {
        val wide = Math.max(1, context.resources.displayMetrics.widthPixels - dp(32))
        val shape = if (found.width > 0 && found.height > 0) found.height.toDouble() / found.width else 0.5625
        val tall = Math.min(dp(360), Math.max(dp(80), (wide * shape).toInt()))
        val params = box.layoutParams
        if (params.height != tall) {
            params.height = tall
            box.layoutParams = params
        }
        box.show(found, wide, tall)
        avatar.show(found.message.sender)
        name.text = found.title
        place.text = tools.placeOf(context, found)
    }
}

/** A file or link's picture, or an icon when it has none. */
private class Face(context: Context, private val icons: Resources?, round: Int, badge: Int, iconSize: Int) {
    val view = FrameLayout(context)
    private val box = PreviewBox(context, round, badge)
    private val icon = ImageView(context)

    init {
        view.addView(box, FrameLayout.LayoutParams(MATCH, MATCH))
        view.addView(icon, FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER))
    }

    fun show(found: Found, wide: Int, tall: Int) {
        box.show(found, wide, tall)
        val pictured = found.picture != null
        icon.visibility = if (pictured) View.GONE else View.VISIBLE
        if (pictured) return
        val color = muted(view.context)
        val link = found.kind == FoundKind.LINK
        icon.setImageDrawable(PickRow.ownIcon(icons, if (link) "new_icon_link" else "new_icon_file", color))
    }
}

private fun muted(context: Context) = ThemeUi.color(context, "colorTextMuted", Color.GRAY)

/**
 * Who sent a file or link, and where, on a line each in the grid ([split]) and on one in the list. Under a link, tapping
 * this opens its message, as the rest opens the link; a file's is only part of its card, like in newer Discord.
 */
private class From(context: Context, private val tools: CellTools, private val split: Boolean, found: () -> Found?) {
    val view = LinearLayout(context)
    private val avatar = Avatar(context, ThemeUi.dp(context, 16))
    private val text = line(context)
    private val place = if (split) line(context) else null

    init {
        view.orientation = LinearLayout.VERTICAL
        addLine(avatar.view, text, 0)
        if (place != null) {
            place.setTextColor(muted(context))
            val icon = ImageView(context)
            val drawable = tools.iconOfChannel(context, muted(context))
            icon.setImageDrawable(drawable)
            // A DM has the day there.
            if (drawable == null) icon.visibility = View.GONE
            addLine(icon, place, ThemeUi.dp(context, 4))
        }
        view.background = pressable(context, Color.TRANSPARENT, 0)
        tools.listen(view, tools.openMessage, found)
    }

    private fun addLine(icon: View, text: View, top: Int) {
        val context = view.context
        val row = LinearLayout(context)
        row.gravity = Gravity.CENTER_VERTICAL
        val size = ThemeUi.dp(context, 16)
        row.addView(icon, LinearLayout.LayoutParams(size, size).apply { marginEnd = ThemeUi.dp(context, if (split) 4 else 6) })
        row.addView(text, LinearLayout.LayoutParams(0, WRAP, 1f))
        view.addView(row, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = top })
    }

    fun show(found: Found) {
        val opens = found.kind == FoundKind.LINK
        view.isClickable = opens
        view.isLongClickable = opens
        view.isFocusable = opens
        avatar.show(found.message.sender)
        text.text = if (split) tools.nameOf(found.message.sender) else tools.placeOf(view.context, found)
        place?.text = tools.channelOf(view.context, found)
    }
}

/** The grid's card for a file or link, measured from newer Discord's. */
internal class CardCell private constructor(card: Card, tools: CellTools) : FoundCell(card, tools) {
    private val face = Face(context, tools.icons, 0, 0, dp(32))
    private val name = title(context, 16f)
    private val about = line(context)
    private val from = From(context, tools, split = true) { found }

    constructor(context: Context, tools: CellTools) : this(Card(context), tools)

    init {
        val pad = dp(12)
        card.addView(face.view, LinearLayout.LayoutParams(MATCH, dp(FACE_DP)))
        card.addView(name, LinearLayout.LayoutParams(MATCH, WRAP).apply { setMargins(pad, pad, pad, 0) })
        card.addView(about, LinearLayout.LayoutParams(MATCH, WRAP).apply { setMargins(pad, dp(4), pad, 0) })
        // Reaches the card's edges, so it's easy to tap.
        from.view.setPadding(pad, dp(8), pad, pad)
        card.addView(from.view, LinearLayout.LayoutParams(MATCH, WRAP))
        // Newer Discord's has the color this version's pages have already.
        card.background = pressable(context, CardColorsFix.card(context) ?: Color.TRANSPARENT, dp(12))
        tools.listen(card) { found }
    }

    /** With round corners, which everything in it is cut to, and a thin line around it. */
    private class Card(context: Context) : LinearLayout(context) {
        private val radius = ThemeUi.dp(context, 12).toFloat()
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = Math.max(1, ThemeUi.dp(context, 1)).toFloat()
            color = ModernColors.line(context)
        }

        init {
            orientation = VERTICAL
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, radius)
            }
            clipToOutline = true
        }

        override fun dispatchDraw(canvas: Canvas) {
            super.dispatchDraw(canvas)
            val half = edge.strokeWidth / 2
            canvas.drawRoundRect(half, half, width - half, height - half, radius - half, radius - half, edge)
        }
    }

    override fun show(found: Found) {
        face.show(found, Math.max(1, context.resources.displayMetrics.widthPixels / MediaList.cardsAcross(context)), dp(FACE_DP))
        name.text = found.title
        // The same height for all, so the cards of a row line up.
        about.text = tools.aboutOf(found) ?: " "
        val link = found.kind == FoundKind.LINK
        about.setTextColor(if (link) ThemeUi.color(context, "colorTextLink", ModernColors.accent(context)) else muted(context))
        from.show(found)
    }

    private companion object {
        const val FACE_DP = 140
    }
}

/** The list's row for a file or link. */
internal class RowCell private constructor(row: LinearLayout, tools: CellTools) : FoundCell(row, tools) {
    private val face = Face(context, tools.icons, dp(8), 24, dp(24))
    private val name = title(context, 15f)
    private val about = line(context)
    private val from = From(context, tools, split = false) { found }

    constructor(context: Context, tools: CellTools) : this(LinearLayout(context), tools)

    init {
        row.gravity = Gravity.CENTER_VERTICAL
        val side = dp(16)
        row.setPadding(side, dp(10), side, dp(10))
        row.addView(face.view, LinearLayout.LayoutParams(dp(FACE_DP), dp(FACE_DP)))
        val texts = LinearLayout(context)
        texts.orientation = LinearLayout.VERTICAL
        texts.addView(name)
        texts.addView(about)
        // Room around it, so it can be tapped.
        from.view.setPadding(0, dp(6), 0, dp(6))
        texts.addView(from.view, LinearLayout.LayoutParams(MATCH, WRAP))
        row.addView(texts, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(12) })
        row.background = pressable(context, Color.TRANSPARENT, 0)
        tools.listen(row) { found }
    }

    override fun show(found: Found) {
        face.show(found, dp(FACE_DP), dp(FACE_DP))
        name.text = found.title
        val details = tools.aboutWithDate(context, found)
        about.text = details
        about.visibility = if (details == null) View.GONE else View.VISIBLE
        from.show(found)
    }

    private companion object {
        const val FACE_DP = 56
    }
}

/** What's under the last one: that more is coming, or why nothing is. */
internal class EndCell private constructor(column: LinearLayout, private val search: MediaSearch) : RecyclerView.ViewHolder(column) {
    private val waiting = ProgressBar(column.context)
    private val text = line(column.context)

    constructor(context: Context, search: MediaSearch) : this(LinearLayout(context), search)

    init {
        val context = column.context
        column.orientation = LinearLayout.VERTICAL
        column.gravity = Gravity.CENTER
        column.layoutParams = RecyclerView.LayoutParams(MATCH, WRAP)
        val pad = ThemeUi.dp(context, 24)
        column.setPadding(pad, pad, pad, pad)
        waiting.indeterminateTintList = ColorStateList.valueOf(ModernColors.accent(context))
        val size = ThemeUi.dp(context, 32)
        column.addView(waiting, LinearLayout.LayoutParams(size, size))
        text.maxLines = 4
        text.textSize = 14f
        text.gravity = Gravity.CENTER
        column.addView(text, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = ThemeUi.dp(context, 8) })
        column.setOnClickListener { search.again() }
    }

    fun show() {
        val state = search.state
        val loads = state == MediaSearch.State.MORE || state == MediaSearch.State.INDEXING
        waiting.visibility = if (loads) View.VISIBLE else View.GONE
        val words = when (state) {
            MediaSearch.State.MORE -> null
            MediaSearch.State.INDEXING -> "Discord is still going through this channel. This can take a moment."
            MediaSearch.State.PAUSED -> "Nothing in the last messages. Tap to look further back."
            MediaSearch.State.FAILED -> "Couldn't load this. Tap to try again."
            MediaSearch.State.DONE -> search.tab.nothing
        }
        text.text = words
        text.visibility = if (words == null) View.GONE else View.VISIBLE
        itemView.isClickable = state == MediaSearch.State.PAUSED || state == MediaSearch.State.FAILED
    }
}
