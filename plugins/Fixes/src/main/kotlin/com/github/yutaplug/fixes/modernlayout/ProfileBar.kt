package com.github.yutaplug.fixes.modernlayout

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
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
import androidx.core.view.ViewCompat
import com.aliucord.Utils
import com.aliucord.wrappers.users.globalName
import com.discord.api.presence.ClientStatus
import com.discord.models.presence.Presence
import com.discord.stores.StoreStream
import com.discord.utilities.icon.IconUtils
import com.discord.utilities.presence.PresenceUtils
import com.discord.utilities.view.text.SimpleDraweeSpanTextView
import com.discord.views.user.UserAvatarPresenceView
import com.discord.views.user.UserAvatarPresenceViewController
import com.discord.widgets.tabs.NavigationTab
import com.discord.widgets.tabs.TabsHostBottomNavigationView
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.fakenitro.DecorFix
import com.github.yutaplug.fixes.profilestyles.ProfileStylesFix
import com.github.yutaplug.fixes.statusline.StatusLineFix
import com.github.yutaplug.fixes.tabletlayout.DockedPanels
import com.lytefast.flexinput.R

/**
 * Discord's bottom tabs as newer Discord's floating profile bar. The tabs stay the same views in the same row, so
 * Discord still sets their taps, badges and colors: the You tab comes first and gets the name and status, and the
 * others become the icons after it. The way back from another tab is tapping that tab again, or a Home icon that only
 * shows there ([Shown.tapAgain]).
 *
 * What's around the card is see-through. The lists under it leave room for the bar's height by themselves, and the
 * other pages through [PagesBehind]. Kept in a tag on [bar], so it goes with it.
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
    /** Writes your activity and status. */
    private val statusLine: StatusLineFix,
    onSwipe: () -> Unit,
) {
    /**
     * How the bar is drawn: with the picture inside of the card, with fully round ends, what you wear on it, and with
     * newer Discord's bell for your mentions, or Discord's old icon for them. With [newThemes], the tabs' color is New
     * themes' and not a custom theme's.
     */
    class Look(
        val small: Boolean,
        val pill: Boolean,
        val allowed: BarLooks.Allowed,
        val hasBell: Boolean,
        val newThemes: Boolean,
    )

    /**
     * Which icons the user wants on the bar, whether tapping the open tab again goes home, instead of a Home icon, and
     * how it moves.
     */
    class Shown(
        val tapAgain: Boolean,
        val friends: Boolean,
        val search: Boolean,
        val mentions: Boolean,
        val swipes: Boolean,
        val slides: Boolean,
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

    /** Above the card's row. A decoration sticks out of the big picture. */
    private val top = if (look.small) 4 else 6

    private val lightText = BehindLists.hasLightText(bar)
    private val holder = SwipeFrame(context, onSwipe)
    private val words = LinearLayout(context)
    private val nameLine = LinearLayout(context)
    private val name = TextView(context, null, 0, R.i.UiKit_TextView_Semibold)
    private val tag = LinearLayout(context)
    private val tagIcon = SimpleDraweeView(context)
    private val tagText = TextView(context, null, 0, R.i.UiKit_TextView_Semibold)
    private val status = SimpleDraweeSpanTextView(context, null)
    private val decoration = SimpleDraweeView(context)
    private val plate = PlateView(context)
    private val unread = TextView(context, null, 0, R.i.TabsHostBottomNavNotificationBadge)

    private val behind = BehindLists(bar)
    private val pages = PagesBehind(bar)
    private val fade = ListFade(bar, dp(top) + dp(height) / 2)
    private val card = FrameLayout(context)

    // Read before the tabs lose their backgrounds.
    private val cover = CardCover(context, if (look.newThemes) null else CardCover.customTabs(bar, frame, row))
    private val cardBack = CardBack(card, behind, cover)
    private var selected: Any? = null
    private val slide = SettingsSlide(bar) { setFade() }

    /** The red circles' shapes: they, and your status, have a border in the color of what's behind them. */
    private val circles = ArrayList<Pair<TextView, GradientDrawable>>()

    /** Whether those borders have their color. It's only known once the lists are there. */
    private var settled = false
    private var decorationShown: String? = null
    private var plateShown: String? = null
    private var tagIconShown: String? = null

    /** What your status line was written from: your status, and the options for its icons ([StatusLineFix.barLook]). */
    private var presence: Presence? = null
    private var lineLook = 0

    private fun dp(value: Int) = ThemeUi.dp(context, value)

    /** The card on [under], or on the channel list's color. */
    private fun cardColor(under: Int? = null): Int {
        val below = if (lightText) Color.BLACK else Color.WHITE
        val list = under ?: ColorUtils.compositeColors(ThemeUi.color(context, "colorBackgroundSecondary", below), below)
        return ColorUtils.compositeColors(cover.over(list), list)
    }

    private fun dress() {
        val color = cardColor()
        makeCard()

        change(bar)
        bar.background = fade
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
                setMargins(if (wide) dp(SIDE) else 0, dp(top), if (wide) dp(SIDE) else 0, dp(BELOW))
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
        addDecoration()
        addWords()

        for (icon in icons) resize(icon, dp(GLYPH), dp(GLYPH))
        addUnread()
        for (tab in listOf(home, friends, search, mentions)) {
            change(tab)
            tab.setPadding(0, 0, 0, 0)
            tab.clipChildren = false
            tab.layoutParams = LinearLayout.LayoutParams(dp(ICON), ViewGroup.LayoutParams.MATCH_PARENT)
            var i = 0
            while (i < tab.childCount) {
                val badge = tab.getChildAt(i++) as? TextView ?: continue
                change(badge)
                val circle = GradientDrawable().apply {
                    setColor(ContextCompat.getColor(context, Utils.getResId("status_red_500", "color")))
                    cornerRadius = dp(10).toFloat()
                }
                badge.background = circle
                circles.add(badge to circle)
            }
        }
        setTabBacks(false)
        // Newer icons draws this one as newer Discord's bell. Its color is a tint, which stays.
        if (look.hasBell) {
            bell.setImageDrawable(ContextCompat.getDrawable(context, Utils.getResId("ic_notifications_white_24dp", "drawable")))
        }
        avatar.setAvatarBackgroundColor(color)
        for (circle in circles) circle.second.setStroke(dp(2), color)
    }

    /** Where the icons light up. On a nameplate they're on a dark square too, like in newer Discord. */
    private fun setTabBacks(onPlate: Boolean) {
        val square = if (lightText) Color.BLACK else Color.WHITE
        for (tab in listOf(home, friends, search, mentions)) {
            tab.background = RippleDrawable(
                ColorStateList.valueOf(ModernColors.pressed(context)),
                if (onPlate) centered(ColorUtils.setAlphaComponent(square, SQUARE_ALPHA)) else null,
                centered(Color.WHITE),
            )
        }
    }

    private fun centered(color: Int) = CenteredSquare(dp(32), dp(8).toFloat(), color)

    private fun makeCard() {
        val radius = dp(this.radius).toFloat()
        card.background = cardBack
        card.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, radius)
            }
        }
        card.clipToOutline = true
        plate.visibility = View.GONE
        if (isRtl()) plate.scaleX = -1f
        // Nameplates are 16:3.
        card.addView(
            plate,
            FrameLayout.LayoutParams(dp(CARD * 16 / 3), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END),
        )
    }

    private fun isRtl() = context.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL

    /** Between the picture and your status, 1.2 times the picture's size. */
    private fun addDecoration() {
        val around = avatar.findViewById<View>(Utils.getResId("avatar_container", "id")) as? FrameLayout ?: return
        change(around)
        around.clipChildren = false
        val size = dp(picture * 6 / 5)
        decoration.visibility = View.INVISIBLE
        around.addView(decoration, FrameLayout.LayoutParams(size, size, Gravity.CENTER))
    }

    /** How many mentions are unread, where Discord puts the number on Friends: 12dp from the icon's middle, at 135 degrees. */
    private fun addUnread() {
        val away = dp(12) * 0.7071f
        unread.translationX = away
        unread.translationY = away
        unread.visibility = View.GONE
        mentions.addView(
            unread,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(20), Gravity.CENTER),
        )
    }

    /** The part of the card with the name lights up while it's pressed. */
    private fun pressedCard(): Drawable {
        val shape = GradientDrawable().apply {
            setColor(Color.WHITE)
            cornerRadius = dp(radius).toFloat()
        }
        val rtl = isRtl()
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
        addTag()
        val arrow = ImageView(context)
        arrow.setImageDrawable(ContextCompat.getDrawable(context, Utils.getResId("ic_chevron_down_white_12dp", "drawable")))
        // Not a tint, whose color Themes and Themer change when it's one of Discord's.
        arrow.setColorFilter(ModernColors.strong(context))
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
        nameLine.gravity = Gravity.CENTER_VERTICAL
        // As wide as they need, but only the name gets shorter when they don't fit.
        nameLine.addView(name, LinearLayout.LayoutParams(wrap, wrap, 1f))
        nameLine.addView(tag, LinearLayout.LayoutParams(wrap, wrap).apply { marginStart = dp(5) })
        nameLine.addView(arrow, LinearLayout.LayoutParams(dp(20), dp(20)))
        words.addView(nameLine, LinearLayout.LayoutParams(wrap, wrap))
        words.addView(status, LinearLayout.LayoutParams(wrap, wrap).apply { topMargin = dp(1) })
        you.addView(
            words,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, wrap, Gravity.CENTER_VERTICAL).apply {
                marginStart = dp(pictureStart + picture + if (look.small) 10 else 13)
                marginEnd = dp(4)
            },
        )
    }

    /** Your server tag, after your name. */
    private fun addTag() {
        tag.gravity = Gravity.CENTER_VERTICAL
        tag.setPadding(dp(4), 0, dp(4), 0)
        tag.background = GradientDrawable().apply {
            setColor(ModernColors.pressed(context))
            cornerRadius = dp(4).toFloat()
        }
        tag.visibility = View.GONE
        tagText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        tagText.setTextColor(ModernColors.strong(context))
        tagText.setSingleLine()
        tagText.includeFontPadding = false
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        tag.addView(tagIcon, LinearLayout.LayoutParams(dp(13), dp(13)).apply { marginEnd = dp(2) })
        tag.addView(tagText, LinearLayout.LayoutParams(wrap, wrap))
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
        if (shown.mentions) showUnread()
        // Back from the settings, where its icons may have changed: Discord only sends your status when that changes.
        if (presence != null) {
            val now = statusLine.barLook()
            if (now != lineLook) {
                lineLook = now
                writeLine()
            }
        }

        this.selected = selected
        // In the tablet layout the settings are next to the bar, and the home screen never goes away.
        slide.follow(selected, shown.slides && !DockedPanels.hasBar(bar))
        setFade()
        settle()
        // The first update comes before the screen is laid out and drawn.
        if (!settled) bar.postDelayed({ if (of(bar) === this) settle() }, SETTLE)
    }

    /** In the tablet layout, whose channel list can be narrower than elsewhere: [list] is its width. */
    fun fitUnder(list: Int) {
        val place = holder.layoutParams ?: return
        val width = list - 2 * dp(SIDE)
        if (place.width == width) return
        place.width = width
        holder.layoutParams = place
    }

    /** While the settings slide in or out, they're what's right behind the bar. */
    private fun setFade() {
        val page = if (DockedPanels.hasBar(bar)) null else pages.of(if (slide.isRunning) NavigationTab.SETTINGS else selected)
        fade.over = page ?: behind
    }

    /** After Discord has ended the page of the open tab above the bar, which is [height] tall. */
    fun reach(tab: Any?, height: Int) = if (DockedPanels.hasBar(bar)) pages.undo() else pages.reach(tab, height)

    /**
     * The unread mentions in servers, which is what the bell opens. Unread direct messages have their numbers in the
     * server list. Discord updates the tabs each time one of its counts changes.
     */
    private fun showUnread() {
        val channels = StoreStream.getChannels()
        var count = 0
        for ((id, number) in StoreStream.getMentions().mentionCounts) {
            if (channels.getChannel(id)?.i() != 0L) count += number
        }
        val text = count.toString()
        if (unread.text.toString() != text) unread.text = text
        unread.visibility = if (count > 0) View.VISIBLE else View.GONE
    }

    /**
     * After Discord has made room under the bar for what's at the bottom of the screen, [inset] pixels. With a keyboard
     * that lifted the bar on top of it, and in a chat showed it for a moment, as Discord then moves it away from its old
     * height. The card stays at the bottom instead, behind the keyboard. The bar is still as tall as the keyboard, as
     * the pages end where it starts then.
     */
    fun stayDown(inset: Int) {
        // Without the keyboard. What Discord hands out doesn't tell the two apart.
        val below = ViewCompat.getRootWindowInsets(bar)?.stableInsetBottom ?: return
        val own = dp(top) + dp(height) + dp(BELOW)
        val covered = inset - below - own
        // Only the row of buttons that shows with a real keyboard wouldn't hide it: the bar goes on top of that.
        if (covered < 0) {
            if (bar.paddingTop != 0) bar.setPadding(bar.paddingLeft, 0, bar.paddingRight, bar.paddingBottom)
        } else {
            bar.setPadding(bar.paddingLeft, covered, bar.paddingRight, below)
        }
    }

    /** With a see-through theme, the borders get about the color of the picture behind them. */
    private fun settle() {
        if (settled || !behind.isReady() || avatar.width == 0) return
        settled = true
        // The bar may have been drawn before the lists were there.
        bar.invalidate()
        card.invalidate()
        val plain = behind.color()
        fun colorAt(view: View) = cardColor(plain ?: behind.average(view))
        avatar.setAvatarBackgroundColor(colorAt(avatar))
        for ((badge, circle) in circles) circle.setStroke(dp(2), colorAt(badge.parent as View))
    }

    /** [state] is what the picture shows: you, and your status. */
    fun show(state: UserAvatarPresenceView.a) {
        val user = state.a
        name.text = user.globalName?.takeIf { it.trim().isNotEmpty() } ?: user.username
        ProfileStylesFix.paintName(name, user, user.id, 0L)
        presence = state.b
        lineLook = statusLine.barLook()
        writeLine()
        wear(BarLooks.of(user, look.allowed, !lightText), user.id)
    }

    private fun writeLine() {
        val presence = presence
        if (presence == null || !statusLine.fillBarLine(status, presence)) {
            PresenceUtils.setPresenceText(presence, false, status, true, false)
        }
        // Discord's text for others, to whom invisible is offline.
        if (presence?.status == ClientStatus.INVISIBLE && presence.activities.isNullOrEmpty()) {
            status.text = context.getString(Utils.getResId("status_invisible", "string"))
        }
    }

    private fun wear(looks: BarLooks, userId: Long) {
        if (looks.decoration == null) {
            decorationShown = null
            decoration.visibility = View.INVISIBLE
            // One from Decor, when that's on.
            if (look.allowed.decoration) DecorFix.wear(decoration, userId)
        } else {
            decoration.visibility = View.VISIBLE
            if (looks.decoration != decorationShown) IconUtils.setIcon(decoration, looks.decoration)
            decorationShown = looks.decoration
        }

        val onPlate = looks.nameplate != null
        if (onPlate != (plateShown != null)) setTabBacks(onPlate)
        if (onPlate && looks.nameplate != plateShown) IconUtils.setIcon(plate, looks.nameplate)
        plateShown = looks.nameplate
        plate.visibility = if (onPlate) View.VISIBLE else View.GONE
        cardBack.plate = looks.nameplateColor

        tag.visibility = if (looks.tag != null) View.VISIBLE else View.GONE
        tagText.text = looks.tag
        tagIcon.visibility = if (looks.tagIcon != null) View.VISIBLE else View.GONE
        if (looks.tagIcon != null && looks.tagIcon != tagIconShown) IconUtils.setIcon(tagIcon, looks.tagIcon)
        tagIconShown = looks.tagIcon
    }

    private fun change(view: View) {
        befores.add(Before(view))
    }

    /** The home screen is behind the settings then, and Discord updates its tabs when it's back in front. */
    fun undo() {
        bar.setTag(tagKey, null)
        slide.stop()
        pages.undo()
        (decoration.parent as? ViewGroup)?.removeView(decoration)
        mentions.removeView(unread)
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
        private const val LIST = 360
        private const val SIDE = 8
        private const val BELOW = 8
        private const val AVATAR = 60
        private const val SMALL_AVATAR = 40
        private const val CARD = 56
        private const val RADIUS = 16
        private const val ICON = 36
        private const val GLYPH = 20

        /** In milliseconds. */
        private const val SETTLE = 500L

        /** Measured in newer Discord's bar. */
        private const val SQUARE_ALPHA = 0x99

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
        fun make(
            bar: TabsHostBottomNavigationView,
            look: Look,
            statusLine: StatusLineFix,
            onSwipe: () -> Unit,
        ): ProfileBar? {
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
                statusLine,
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
