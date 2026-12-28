package com.github.yutaplug.fixes.profilepickers

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aliucord.Utils
import com.aliucord.wrappers.users.globalName
import com.discord.models.user.MeUser
import com.discord.stores.StoreStream
import com.discord.utilities.icon.IconUtils
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.activities.AvatarDecorations
import com.github.yutaplug.fixes.modernlayout.BarLooks
import com.github.yutaplug.fixes.modernlayout.PlateView
import com.github.yutaplug.fixes.onboarding.PickRow
import com.github.yutaplug.fixes.profilestyles.AssetFiles
import com.github.yutaplug.fixes.profilestyles.FrameView
import com.github.yutaplug.fixes.profilestyles.showFrameSku
import com.github.yutaplug.fixes.updater.UpdaterUi
import com.google.android.material.card.MaterialCardView
import com.lytefast.flexinput.R
import com.discord.models.guild.Guild as Server

/** The parts the User Profile rows and their sheets are made of. */
internal object PickerViews {
    const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
    const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT

    fun displayName(me: MeUser): String = me.globalName?.takeIf { it.trim().isNotEmpty() } ?: me.username

    fun strong(context: Context) = ThemeUi.color(context, "colorHeaderPrimary", Color.WHITE)

    /** A line of 16sp text in the theme's strongest color. */
    fun line(context: Context, content: CharSequence) = TextView(context, null, 0, R.i.UiKit_TextView_Semibold).apply {
        text = content
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        setTextColor(strong(context))
        setSingleLine()
        ellipsize = android.text.TextUtils.TruncateAt.END
    }

    /** Small muted text in the middle, for what a list is waiting for or why it's empty. */
    fun note(context: Context) = TextView(context, null, 0, R.i.UiKit_TextView_Subtext).apply {
        gravity = Gravity.CENTER
        val side = ThemeUi.dp(context, 16)
        setPadding(side, ThemeUi.dp(context, 12), side, ThemeUi.dp(context, 12))
        layoutParams = LinearLayout.LayoutParams(MATCH, WRAP)
    }

    /** A small header, like the User Profile page's own. */
    fun header(context: Context, title: String) = TextView(context, null, 0, R.i.UserProfile_Section_Header).apply {
        text = title
        setPadding(0, ThemeUi.dp(context, 8), 0, 0)
        layoutParams = LinearLayout.LayoutParams(WRAP, WRAP).apply {
            val side = ThemeUi.dp(context, 16)
            setMargins(side, ThemeUi.dp(context, 8), side, ThemeUi.dp(context, 8))
        }
    }

    /** A card of the page, on the color its "About me" card has. */
    fun card(context: Context) = MaterialCardView(context).apply {
        setCardBackgroundColor(ThemeUi.color(context, "colorBackgroundSecondary", Color.DKGRAY))
        radius = ThemeUi.dp(context, 8).toFloat()
        cardElevation = 0f
        strokeWidth = 0
        layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply {
            val side = ThemeUi.dp(context, 16)
            setMargins(side, 0, side, ThemeUi.dp(context, 8))
        }
    }

    /** The theme's background for something that can be tapped, or null. */
    fun ripple(context: Context): Drawable? {
        val value = TypedValue()
        val found = context.theme.resolveAttribute(ThemeUi.resourceId("selectableItemBackground", "attr"), value, true)
        return if (found && value.resourceId != 0) ContextCompat.getDrawable(context, value.resourceId) else null
    }

    /** [tiles] in rows of [columns], each [height]dp high. */
    fun grid(context: Context, tiles: List<View>, columns: Int, height: Int): LinearLayout {
        val gap = ThemeUi.dp(context, 4)
        val grid = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply {
                val side = ThemeUi.dp(context, 12)
                setMargins(side, 0, side, 0)
            }
        }
        var at = 0
        while (at < tiles.size) {
            val row = LinearLayout(context)
            var column = 0
            while (column < columns) {
                // Empty places keep the last row's tiles as wide as the others.
                val tile = if (at < tiles.size) tiles[at] else View(context)
                row.addView(tile, LinearLayout.LayoutParams(0, ThemeUi.dp(context, height), 1f).apply { setMargins(gap, gap, gap, gap) })
                at++
                column++
            }
            grid.addView(row, LinearLayout.LayoutParams(MATCH, WRAP))
        }
        return grid
    }

    /** Something to pick in a sheet: a dark rounded square with [content], outlined while it's [picked]. */
    @SuppressLint("ViewConstructor")
    class Tile(context: Context, content: View?, params: FrameLayout.LayoutParams = middle()) : FrameLayout(context) {
        private val outline = GradientDrawable().apply { cornerRadius = ThemeUi.dp(context, 8).toFloat() }

        var picked = false
            set(value) {
                field = value
                isSelected = value
                val color = if (value) ThemeUi.color(context, "colorControlBrandForeground", UpdaterUi.BRAND) else Color.TRANSPARENT
                outline.setStroke(ThemeUi.dp(context, 2), color)
            }

        init {
            background = GradientDrawable().apply {
                cornerRadius = ThemeUi.dp(context, 8).toFloat()
                setColor(ThemeUi.color(context, "colorBackgroundSecondary", Color.DKGRAY))
            }
            roundCorners(this, 8)
            if (content != null) addView(content, params)
            // Over the content, which a nameplate fills the tile with.
            addView(View(context).apply { background = outline }, LayoutParams(MATCH, MATCH))
            picked = false
        }

        companion object {
            fun middle() = LayoutParams(WRAP, WRAP, Gravity.CENTER)

            fun filled() = LayoutParams(MATCH, MATCH)
        }
    }

    fun roundCorners(view: View, dp: Int) {
        val radius = ThemeUi.dp(view.context, dp).toFloat()
        view.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, radius)
        }
        view.clipToOutline = true
    }

    /** Your picture, [size]dp wide, with a decoration around it. Animated only when it's shown alone. */
    @SuppressLint("ViewConstructor")
    class Portrait(context: Context, size: Int, private val animated: Boolean) : FrameLayout(context) {
        private val decoration = SimpleDraweeView(context)
        private var shown: String? = null

        init {
            clipChildren = false
            clipToPadding = false
            // From one of Discord's rows, for its round shape.
            val row = LayoutInflater.from(context)
                .inflate(Utils.getResId("widget_manage_reactions_result_user", "layout"), null) as ViewGroup
            val picture = row.findViewById<SimpleDraweeView>(Utils.getResId("manage_reactions_result_user_avatar", "id"))
            row.removeView(picture)
            val pixels = ThemeUi.dp(context, size)
            addView(picture, LayoutParams(pixels, pixels, Gravity.CENTER))
            StoreStream.getUsers().me?.let { IconUtils.setIcon(picture, IconUtils.getForUser(it, false, pixels)) }
            // Decorations are 1.2 times as big as the picture.
            addView(decoration, LayoutParams(pixels * 6 / 5, pixels * 6 / 5, Gravity.CENTER))
        }

        fun wear(item: LookItem?) {
            decoration.visibility = if (item == null) View.INVISIBLE else View.VISIBLE
            if (item == null || item.asset == shown) return
            shown = item.asset
            val still = AvatarDecorations.imageUrl(item.asset, 128)
            IconUtils.setIcon(decoration, if (animated) still.replace("passthrough=false", "passthrough=true") else still)
        }
    }

    /** A nameplate [height]dp high at the end of its frame, fading out toward the start, with [content] on it. */
    @SuppressLint("ViewConstructor")
    class Plate(context: Context, height: Int, content: View?) : FrameLayout(context) {
        private val picture = PlateView(context)
        private var shown: String? = null

        init {
            val rtl = resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
            if (rtl) picture.scaleX = -1f
            // Nameplates are 16:3.
            addView(picture, LayoutParams(ThemeUi.dp(context, height * 16 / 3), MATCH, Gravity.END))
            if (content != null) addView(content, LayoutParams(MATCH, MATCH))
        }

        fun wear(item: LookItem?) {
            picture.visibility = if (item == null) View.GONE else View.VISIBLE
            val light = Color.red(strong(context)) < 128
            val color = if (item == null) 0 else BarLooks.colorOf(item.palette, light)
            background = if (color == 0) {
                null
            } else {
                val clear = color and 0xFFFFFF
                val way = GradientDrawable.Orientation.LEFT_RIGHT
                GradientDrawable(way, intArrayOf(clear or (0x1A shl 24), clear or (0x4D shl 24))).apply {
                    cornerRadius = ThemeUi.dp(context, 8).toFloat()
                }
            }
            if (item == null || item.asset == shown) return
            shown = item.asset
            IconUtils.setIcon(picture, "https://cdn.discordapp.com/assets/collectibles/${item.asset}img.png?passthrough=true")
        }
    }

    /** One of newer Discord's icons, which Fixes has as `new_icon_...`, in the color of the page's arrows. */
    fun ownIcon(context: Context, name: String): Drawable? = PickRow.ownIcon(
        ProfilePickersFix.active?.resources,
        "new_icon_$name",
        ThemeUi.color(context, "colorInteractiveNormal", Color.LTGRAY),
    )

    /** The crossed-out circle newer Discord has for None. */
    fun noneIcon(context: Context) = ImageView(context).apply { setImageDrawable(ownIcon(context, "deny")) }

    /** What the None tile shows. */
    fun none(context: Context) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        val size = ThemeUi.dp(context, 24)
        addView(noneIcon(context), LinearLayout.LayoutParams(size, size).apply { bottomMargin = ThemeUi.dp(context, 4) })
        addView(line(context, "None").apply { setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f) }, LinearLayout.LayoutParams(WRAP, WRAP))
    }

    /** A profile effect's small still picture. Decoded here: Discord's own decoder would play and keep every frame. */
    @SuppressLint("ViewConstructor")
    class EffectPicture(context: Context) : ImageView(context) {
        private var shown: String? = null

        fun wear(item: LookItem?) {
            val link = item?.asset?.takeIf { it.isNotEmpty() }
            if (link == shown) return
            shown = link
            setImageDrawable(null)
            link ?: return
            Utils.threadPool.execute {
                // The size the web app asks for.
                val file = AssetFiles.get("$link?width=100&height=195") ?: return@execute
                val picture = try {
                    BitmapFactory.decodeFile(file.path)
                } catch (_: Throwable) {
                    null
                } ?: return@execute
                Utils.mainThread.post { if (shown == link) setImageBitmap(picture) }
            }
        }
    }

    /** A small empty profile, [width]dp wide and [top]dp under the top of its place, with a frame on its top edge. */
    @SuppressLint("ViewConstructor")
    class FramedCard(context: Context, width: Int, top: Int, content: View? = null) : FrameLayout(context) {
        private val cardWidth = ThemeUi.dp(context, width)
        private val frame = FrameView(context)

        init {
            // Frames reach above and next to the profile.
            clipChildren = false
            clipToPadding = false
            setPadding(0, ThemeUi.dp(context, top), 0, ThemeUi.dp(context, 8))
            val card = FrameLayout(context).apply { background = profileColor(context) }
            if (content != null) card.addView(content, LayoutParams(WRAP, WRAP, Gravity.CENTER))
            addView(card, LayoutParams(cardWidth, MATCH, Gravity.CENTER_HORIZONTAL))
            addView(frame, LayoutParams(cardWidth, WRAP, Gravity.CENTER_HORIZONTAL))
        }

        fun wear(item: LookItem?) = showFrameSku(item?.sku ?: 0L, frame, item?.details, cardWidth)
    }

    /** A small empty profile's background. */
    fun profileColor(context: Context) = GradientDrawable().apply {
        cornerRadius = ThemeUi.dp(context, 4).toFloat()
        setColor(ThemeUi.color(context, "colorBackgroundTertiary", Color.BLACK))
    }

    /** Shows [server]'s icon, or its letters, in [wrap]: the round picture of Discord's server picker rows. */
    fun showServer(wrap: View, server: Server) {
        val letters = wrap.findViewById<TextView>(Utils.getResId("item_text", "id"))
        val icon = wrap.findViewById<SimpleDraweeView>(Utils.getResId("item_icon", "id"))
        val hasIcon = server.icon != null
        letters.visibility = if (hasIcon) View.GONE else View.VISIBLE
        icon.visibility = if (hasIcon) View.VISIBLE else View.GONE
        if (hasIcon) {
            wrap.background = null
            IconUtils.setIcon(icon, server)
        } else {
            wrap.background = ContextCompat.getDrawable(wrap.context, Utils.getResId("drawable_circle_black", "drawable"))
            letters.text = server.shortName
        }
    }

    /** A picture for [showServer] on its own, in any size. */
    fun serverPicture(context: Context): View {
        val row = LayoutInflater.from(context).inflate(Utils.getResId("widget_guild_selector_item", "layout"), null) as ViewGroup
        // The icon has a size of its own, and would stay in the corner of a bigger picture.
        row.findViewById<View>(Utils.getResId("item_icon", "id")).layoutParams = FrameLayout.LayoutParams(MATCH, MATCH)
        return row.findViewById<View>(Utils.getResId("item_avatar_wrap", "id")).also { row.removeView(it) }
    }

    /** A server's tag as it's shown after names. */
    @SuppressLint("ViewConstructor")
    class Chip(context: Context) : LinearLayout(context) {
        private val badge = SimpleDraweeView(context)
        private val label = line(context, "").apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            includeFontPadding = false
        }

        init {
            gravity = Gravity.CENTER_VERTICAL
            val side = ThemeUi.dp(context, 6)
            val end = ThemeUi.dp(context, 3)
            setPadding(side, end, side, end)
            background = GradientDrawable().apply {
                cornerRadius = ThemeUi.dp(context, 4).toFloat()
                setColor(ThemeUi.faint(context))
            }
            val size = ThemeUi.dp(context, 16)
            addView(badge, LayoutParams(size, size).apply { marginEnd = ThemeUi.dp(context, 4) })
            addView(label, LayoutParams(WRAP, WRAP))
        }

        fun show(tag: ServerTag?) {
            visibility = if (tag?.text == null) View.GONE else View.VISIBLE
            label.text = tag?.text
            badge.visibility = if (tag?.badgeUrl == null) View.GONE else View.VISIBLE
            tag?.badgeUrl?.let { IconUtils.setIcon(badge, it) }
        }
    }
}
