package com.github.yutaplug.fixes.modernlayout

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.aliucord.Utils
import com.aliucord.wrappers.users.globalName
import com.discord.api.presence.ClientStatus
import com.discord.utilities.presence.PresenceUtils
import com.discord.utilities.view.text.SimpleDraweeSpanTextView
import com.discord.views.user.UserAvatarPresenceView
import com.discord.views.user.UserAvatarPresenceViewController
import com.discord.widgets.tabs.NavigationTab
import com.discord.widgets.tabs.TabsHostBottomNavigationView
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.profilestyles.ProfileStylesFix
import com.lytefast.flexinput.R

/**
 * Discord's bottom tabs as newer Discord's floating profile bar. The tabs stay the same views in the same row, so
 * Discord still sets their taps, badges and colors: the You tab comes first and gets the name and status, and the
 * others become the icons after it. The way back from another tab is tapping that tab again, or a Home icon that only
 * shows there ([Shown.tapAgain]).
 *
 * What's around the card is see-through. The lists under it leave room for the bar's height by themselves. Kept in a
 * tag on [bar], so it goes with it.
 */
internal class ProfileBar private constructor(
    private val bar: TabsHostBottomNavigationView,
    private val row: LinearLayout,
    private val you: FrameLayout,
    private val avatar: UserAvatarPresenceView,
    private val bell: ImageView,
    private val home: ViewGroup,
    private val friends: ViewGroup,
    private val search: ViewGroup,
    private val mentions: ViewGroup,
    /** The pictures of those four. */
    private val icons: List<View>,
    private val look: Look,
    onSwipe: () -> Unit,
) {
    /** How the bar is drawn: with the picture inside of the card, and with fully round ends. */
    class Look(val small: Boolean, val pill: Boolean)

    /** Which icons the user wants on the bar, and whether tapping the open tab again goes home, instead of a Home icon. */
    class Shown(
        val tapAgain: Boolean,
        val friends: Boolean,
        val search: Boolean,
        val mentions: Boolean,
        val swipes: Boolean,
    )

    private val context = bar.context
    private val frame = row.parent as LinearLayout
    private val line = frame.getChildAt(0)

    /** What a view looked like before. */
    private class Before(private val view: View) {
        private val background: Drawable? = view.background
        private val params: ViewGroup.LayoutParams = view.layoutParams
        private val padding = intArrayOf(view.paddingLeft, view.paddingTop, view.paddingRight, view.paddingBottom)
        private val clips = (view as? ViewGroup)?.clipChildren

        fun undo() {
            view.background = background
            view.layoutParams = params
            view.setPadding(padding[0], padding[1], padding[2], padding[3])
            if (clips != null) (view as ViewGroup).clipChildren = clips
        }
    }

    private val befores = ArrayList<Before>()
    private val rowPlace = frame.indexOfChild(row)
    private val youPlace = row.indexOfChild(you)
    private val rowTaps = row.isClickable
    private val bellBefore: Drawable? = bell.drawable
    private val sizesBefore = icons.map { intArrayOf(it.layoutParams.width, it.layoutParams.height) }

    // These are in dp.
    private val picture = if (look.small) SMALL_AVATAR else AVATAR
    private val pictureStart = if (look.small) (CARD - SMALL_AVATAR) / 2 else 0
    private val height = if (look.small) CARD else AVATAR
    private val overhang = if (look.small) 0 else OVERHANG
    private val radius = if (look.pill) CARD / 2 else RADIUS

    private val holder = SwipeFrame(context, onSwipe)
    private val words = LinearLayout(context)
    private val name = TextView(context, null, 0, R.i.UiKit_TextView_Semibold)
    private val status = SimpleDraweeSpanTextView(context, null)

    private fun dp(value: Int) = ThemeUi.dp(context, value)

    /** The channel list's color, which the card is a bit lighter than, without letting the list through. */
    private fun cardColor(): Int {
        val lightText = ColorUtils.calculateLuminance(ModernColors.strong(context) or OPAQUE) > 0.5
        val under = if (lightText) Color.BLACK else Color.WHITE
        val list = ColorUtils.compositeColors(ThemeUi.color(context, "colorBackgroundSecondary", under), under)
        return ColorUtils.compositeColors(ModernColors.card(context), list)
    }

    private fun dress() {
        val color = cardColor()
        val card = makeCard(color)

        change(bar)
        bar.background = null
        change(frame)
        frame.background = null
        frame.clipChildren = false
        line.visibility = View.GONE

        // On wide screens it stays under the channel list, which is at most 360dp wide there.
        val screen = context.resources.displayMetrics.widthPixels
        val wide = screen >= dp(LIST + 160)
        val width = Math.min(if (wide) dp(LIST) else screen, row.layoutParams.width) - 2 * dp(SIDE)
        change(row)
        frame.removeView(row)
        row.background = null
        row.clipChildren = false
        row.setPaddingRelative(0, 0, dp(if (look.pill) 12 else 8), 0)
        // A tap between two icons isn't one on the list under them.
        row.isClickable = true
        holder.clipChildren = false
        holder.addView(
            card,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(CARD), Gravity.CENTER_VERTICAL).apply {
                marginStart = dp(overhang)
            },
        )
        holder.addView(row, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        frame.addView(
            holder,
            rowPlace,
            LinearLayout.LayoutParams(width, dp(height)).apply {
                gravity = if (wide) Gravity.START else Gravity.CENTER_HORIZONTAL
                setMargins(if (wide) dp(SIDE) else 0, dp(4), if (wide) dp(SIDE) else 0, dp(8))
            },
        )

        change(you)
        row.removeView(you)
        row.addView(you, 0, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        you.background = pressedCard()
        // After the background: Android takes its insets as padding, which moved the picture and cut it off.
        you.setPadding(0, 0, 0, 0)
        // The status sticks out of the picture a bit.
        you.clipChildren = false
        change(avatar)
        avatar.clipChildren = false
        (avatar.getChildAt(0) as? ViewGroup)?.let { inner ->
            change(inner)
            inner.clipChildren = false
        }
        avatar.layoutParams =
            FrameLayout.LayoutParams(dp(picture), dp(picture), Gravity.START or Gravity.CENTER_VERTICAL).apply {
                marginStart = dp(pictureStart)
            }
        avatar.setAvatarBackgroundColor(color)
        addWords()

        for (icon in icons) resize(icon, dp(GLYPH), dp(GLYPH))
        for (tab in listOf(home, friends, search, mentions)) {
            change(tab)
            tab.setPadding(0, 0, 0, 0)
            tab.clipChildren = false
            tab.layoutParams = LinearLayout.LayoutParams(dp(ICON), ViewGroup.LayoutParams.MATCH_PARENT)
            tab.background = RippleDrawable(
                ColorStateList.valueOf(ModernColors.pressed(context)),
                null,
                CenteredSquare(dp(32), dp(8).toFloat()),
            )
            // The numbers on Home and Friends have a border in the color of what they're on.
            var i = 0
            while (i < tab.childCount) {
                val badge = tab.getChildAt(i++) as? TextView ?: continue
                change(badge)
                badge.background = GradientDrawable().apply {
                    setColor(ContextCompat.getColor(context, Utils.getResId("status_red_500", "color")))
                    setStroke(dp(2), color)
                    cornerRadius = dp(10).toFloat()
                }
            }
        }
        // Its color is a tint, which stays.
        bell.setImageDrawable(ContextCompat.getDrawable(context, Utils.getResId("ic_notifications_white_24dp", "drawable")))
    }

    /** New themes gives the bar the Nitro theme's gradient, as the theme's own colors are see-through. */
    private fun makeCard(color: Int): View {
        val base = bar.background.takeIf { it != null && it !is ColorDrawable } ?: ColorDrawable(color)
        val radius = dp(this.radius).toFloat()
        val edge = GradientDrawable().apply {
            if (base !is ColorDrawable) setColor(ModernColors.card(context))
            cornerRadius = radius
        }
        return View(context).apply {
            background = LayerDrawable(arrayOf(base, edge))
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, radius)
                }
            }
            clipToOutline = true
        }
    }

    /** The part of the card with the name lights up while it's pressed. */
    private fun pressedCard(): Drawable {
        val shape = GradientDrawable().apply {
            setColor(Color.WHITE)
            cornerRadius = dp(radius).toFloat()
        }
        val rtl = context.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val edge = (dp(height) - dp(CARD)) / 2
        val mask = InsetDrawable(shape, if (rtl) 0 else dp(overhang), edge, if (rtl) dp(overhang) else 0, edge)
        return RippleDrawable(ColorStateList.valueOf(ModernColors.pressed(context)), null, mask)
    }

    private fun addWords() {
        name.apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTextColor(ModernColors.strong(context))
            setSingleLine()
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            gravity = Gravity.CENTER_VERTICAL
        }
        ContextCompat.getDrawable(context, Utils.getResId("ic_chevron_down_white_12dp", "drawable"))?.mutate()?.let { arrow ->
            arrow.setTint(ModernColors.strong(context))
            arrow.setBounds(0, 0, dp(20), dp(20))
            name.setCompoundDrawablesRelative(null, null, arrow, null)
        }
        status.apply {
            typeface = TextView(context, null, 0, R.i.UiKit_TextView).typeface
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(ThemeUi.color(context, "colorTextMuted", Color.GRAY))
            setSingleLine()
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
        }
        words.orientation = LinearLayout.VERTICAL
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        words.addView(name, LinearLayout.LayoutParams(wrap, wrap))
        words.addView(status, LinearLayout.LayoutParams(wrap, wrap).apply { topMargin = dp(1) })
        you.addView(
            words,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, wrap, Gravity.CENTER_VERTICAL).apply {
                marginStart = dp(pictureStart + picture + if (look.small) 10 else 13)
                marginEnd = dp(4)
            },
        )
    }

    /** Not with new layout params: a copy of a ConstraintLayout's shares its widget with the first. */
    private fun resize(icon: View, width: Int, height: Int) {
        icon.layoutParams.width = width
        icon.layoutParams.height = height
        icon.requestLayout()
    }

    /** After each of Discord's updates of the tabs, which set these again. */
    fun update(selected: Any?, shown: Shown) {
        // The name takes what the icons leave.
        row.weightSum = -1f
        // The other tabs have neither servers nor messages to switch between.
        holder.swipes = shown.swipes && selected == NavigationTab.HOME
        home.visibility = if (shown.tapAgain || selected == NavigationTab.HOME) View.GONE else View.VISIBLE
        if (shown.tapAgain) {
            // Discord sets every tab's own listener again once another one opens.
            when (selected) {
                NavigationTab.SETTINGS -> you
                NavigationTab.FRIENDS -> friends
                NavigationTab.MENTIONS -> mentions
                else -> null
            }?.setOnClickListener { home.callOnClick() }
        }
        // Discord makes the tabs that aren't open see-through, on top of their fainter color.
        avatar.alpha = 1f
        for (icon in icons) icon.alpha = 1f
        if (!shown.friends) friends.visibility = View.GONE
        if (!shown.search) search.visibility = View.GONE
        if (!shown.mentions) mentions.visibility = View.GONE
    }

    /** [state] is what the picture shows: you, and your status. */
    fun show(state: UserAvatarPresenceView.a) {
        val user = state.a
        name.text = user.globalName?.takeIf { it.trim().isNotEmpty() } ?: user.username
        ProfileStylesFix.paintName(name, user, user.id, 0L)
        val presence = state.b
        PresenceUtils.setPresenceText(presence, false, status, true, false)
        // Discord's text for others, to whom invisible is offline.
        if (presence?.status == ClientStatus.INVISIBLE && presence.activities.isNullOrEmpty()) {
            status.text = context.getString(Utils.getResId("status_invisible", "string"))
        }
    }

    private fun change(view: View) {
        befores.add(Before(view))
    }

    /** The home screen is behind the settings then, and Discord updates its tabs when it's back in front. */
    fun undo() {
        bar.setTag(tagKey, null)
        holder.removeAllViews()
        frame.removeView(holder)
        frame.addView(row, Math.min(rowPlace, frame.childCount))
        you.removeView(words)
        row.removeView(you)
        row.addView(you, Math.min(youPlace, row.childCount))
        for (before in befores) before.undo()
        befores.clear()
        row.isClickable = rowTaps
        line.visibility = View.VISIBLE
        bell.setImageDrawable(bellBefore)
        icons.forEachIndexed { i, icon -> resize(icon, sizesBefore[i][0], sizesBefore[i][1]) }
        avatar.setAvatarBackgroundColor(ThemeUi.color(context, "colorTabsBackground", Color.BLACK))
    }

    companion object {
        private const val OPAQUE = 0xFF shl 24
        private const val LIST = 360
        private const val SIDE = 8
        private const val AVATAR = 60
        private const val SMALL_AVATAR = 40
        private const val CARD = 56
        private const val RADIUS = 16
        private const val ICON = 36
        private const val GLYPH = 20

        /** How far the picture sticks out of the card, which hides the card's corners on that side. */
        private const val OVERHANG = 16

        /** Names a view of an unrelated screen: tags need a resource id. */
        private val tagKey by lazy { Utils.getResId("view_premium_marketing_marketing_title", "id") }

        private val controller by lazy {
            TabsHostBottomNavigationView::class.java.getDeclaredField("userAvatarPresenceViewController")
                .apply { isAccessible = true }
        }

        fun of(bar: View): ProfileBar? = if (tagKey == 0) null else bar.getTag(tagKey) as? ProfileBar

        /** The bar whose You tab [avatar] is in, or null for the pictures elsewhere, like on profiles. */
        fun around(avatar: View): ProfileBar? {
            if (avatar.id != avatarId) return null
            var parent = avatar.parent
            while (parent != null && parent !is TabsHostBottomNavigationView) parent = parent.parent
            return (parent as? View)?.let { of(it) }
        }

        private val avatarId by lazy { id("user_avatar_presence_view") }

        private fun id(name: String) = Utils.getResId("tabs_host_bottom_nav_$name", "id")

        /** Null when the tabs aren't laid out as expected. */
        fun make(bar: TabsHostBottomNavigationView, look: Look, onSwipe: () -> Unit): ProfileBar? {
            if (tagKey == 0) return null
            fun <T : View> part(name: String): T? = bar.findViewById(id(name))
            val row = part<LinearLayout>("tabs_container") ?: return null
            if ((row.parent as? LinearLayout)?.parent !== bar) return null
            val home = part<ViewGroup>("home_item") ?: return null
            val homeIcon = part<View>("home_icon") ?: return null
            val avatar = part<UserAvatarPresenceView>("user_avatar_presence_view") ?: return null
            val bell = part<ImageView>("mentions_icon") ?: return null
            val made = ProfileBar(
                bar,
                row,
                part("user_settings_item") ?: return null,
                avatar,
                bell,
                home,
                part("friends_item") ?: return null,
                part("search_item") ?: return null,
                part("mentions_item") ?: return null,
                listOf(
                    homeIcon,
                    part("friends_icon") ?: return null,
                    part("search_icon") ?: return null,
                    bell,
                ),
                look,
                onSwipe,
            )
            bar.setTag(tagKey, made)
            made.dress()
            // Has the picture's state sent again, for the name and status.
            (controller.get(bar) as? UserAvatarPresenceViewController)?.bind()
            return made
        }
    }
}
