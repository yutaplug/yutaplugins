package com.github.yutaplug.fixes.tabletlayout

import android.graphics.Color
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aliucord.Utils
import com.aliucord.wrappers.users.globalName
import com.discord.utilities.color.ColorCompat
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
 * Discord's tabs as the user area below a docked channel list, like on desktop: your picture, name and status, then
 * Friends, Search, Mentions and a cog for your settings. They stay Discord's own views in their row, so it still sets
 * their taps, badges and colors. Home isn't needed, as the lists never go away.
 *
 * Kept in a tag on [bar]. The floating profile bar has all of this too, so it takes this one's place.
 */
internal class UserArea private constructor(
    private val bar: TabsHostBottomNavigationView,
    private val row: LinearLayout,
    private val you: FrameLayout,
    private val avatar: UserAvatarPresenceView,
    private val home: View,
    /** Friends, Search and Mentions, with the tab each opens. Search opens a window instead. */
    private val others: List<Pair<View, NavigationTab?>>,
) {
    /** How a view was before. */
    private class Before(private val view: View) {
        private val params = view.layoutParams
        private val padding = intArrayOf(view.paddingLeft, view.paddingTop, view.paddingRight, view.paddingBottom)

        fun undo() {
            view.layoutParams = params
            view.setPadding(padding[0], padding[1], padding[2], padding[3])
        }
    }

    private val context = bar.context
    private val befores = (listOf(row, you, avatar) + others.map { it.first }).map { Before(it) }
    private val youPlace = row.indexOfChild(you)
    private val words = LinearLayout(context)
    private val name = TextView(context, null, 0, R.i.UiKit_TextView_Semibold)
    private val status = SimpleDraweeSpanTextView(context, null)
    private val cog = ImageView(context)

    private fun dp(value: Int) = ThemeUi.dp(context, value)

    private fun dress() {
        // Discord makes it as wide as the window's shorter side.
        row.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(HEIGHT))
        row.setPaddingRelative(dp(8), 0, dp(8), 0)

        row.removeView(you)
        row.addView(you, 0, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        you.setPadding(0, 0, 0, 0)
        avatar.layoutParams = FrameLayout.LayoutParams(dp(PICTURE), dp(PICTURE), Gravity.START or Gravity.CENTER_VERTICAL)
            .apply { marginStart = dp(4) }
        addWords()

        for ((tab, _) in others) {
            tab.layoutParams = LinearLayout.LayoutParams(dp(BUTTON), ViewGroup.LayoutParams.MATCH_PARENT)
            tab.setPadding(0, 0, 0, 0)
        }
        cog.setImageDrawable(
            ContextCompat.getDrawable(context, ThemeUi.resourceId("ic_settings_24dp", "drawable"))?.mutate(),
        )
        cog.scaleType = ImageView.ScaleType.CENTER
        cog.contentDescription = context.getString(ThemeUi.resourceId("user_settings", "string"))
        // Like the tabs next to it. Each needs its own copy.
        cog.background = others[0].first.background?.constantState?.newDrawable(context.resources)?.mutate()
        row.addView(cog, LinearLayout.LayoutParams(dp(BUTTON), ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun addWords() {
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        name.setTextColor(ThemeUi.color(context, "colorHeaderPrimary", Color.WHITE))
        status.typeface = TextView(context, null, 0, R.i.UiKit_TextView).typeface
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        status.setTextColor(ThemeUi.color(context, "colorTextMuted", Color.GRAY))
        words.orientation = LinearLayout.VERTICAL
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        for (line in listOf(name, status)) {
            line.setSingleLine()
            line.ellipsize = TextUtils.TruncateAt.END
            words.addView(line, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, wrap))
        }
        you.addView(
            words,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, wrap, Gravity.CENTER_VERTICAL).apply {
                marginStart = dp(4 + PICTURE + 8)
                marginEnd = dp(4)
            },
        )
    }

    /** After each of Discord's updates of the tabs, which set these again. */
    fun update(open: NavigationTab) {
        keepPlaces()
        row.weightSum = -1f
        home.visibility = View.GONE
        avatar.alpha = 1f
        // Your picture and the cog both open your settings, or go back from them. Holding your picture still opens
        // Discord's sheet for your status.
        val atSettings = open == NavigationTab.SETTINGS
        for (button in arrayOf(you, cog)) {
            button.setOnClickListener { select(if (atSettings) NavigationTab.HOME else NavigationTab.SETTINGS) }
        }
        val color = if (atSettings) "colorTabsIconActive" else "colorInteractiveNormal"
        cog.setColorFilter(ColorCompat.getThemedColor(context, ThemeUi.resourceId(color, "attr")))
        for ((view, tab) in others) {
            // Discord makes the tabs that aren't open see-through, on top of their fainter color. Easy to miss here.
            (view as? ViewGroup)?.getChildAt(0)?.alpha = 1f
            if (tab == open) view.setOnClickListener { select(NavigationTab.HOME) }
        }
    }

    /**
     * Ushie's CustomNavBar empties the row on each of Discord's updates and fills it with the tabs picked there, in
     * their order. That took the cog away and moved your picture. The tabs between those two stay as picked.
     */
    private fun keepPlaces() {
        if (row.getChildAt(0) !== you) {
            row.removeView(you)
            row.addView(you, 0)
        }
        if (row.getChildAt(row.childCount - 1) !== cog) {
            row.removeView(cog)
            row.addView(cog)
        }
        // Its own Messages tab, new each time, would share the name's room.
        var i = 1
        while (i < row.childCount - 1) {
            val tab = row.getChildAt(i++)
            if (tab === home || tab.visibility == View.GONE) continue
            val params = tab.layoutParams as LinearLayout.LayoutParams
            if (params.weight == 0f) continue
            tab.layoutParams = LinearLayout.LayoutParams(dp(BUTTON), ViewGroup.LayoutParams.MATCH_PARENT)
            tab.setPadding(0, 0, 0, 0)
        }
    }

    private fun select(tab: NavigationTab) = OpenTab.open(tab)

    /** [state] is what the picture shows: you, and your status. */
    fun show(state: UserAvatarPresenceView.a) {
        val user = state.a
        name.text = user.globalName?.takeIf { it.trim().isNotEmpty() } ?: user.username
        ProfileStylesFix.paintName(name, user, user.id, 0L)
        PresenceUtils.setPresenceText(state.b, false, status, true, false)
    }

    fun undo() {
        bar.setTag(tagKey, null)
        you.removeView(words)
        row.removeView(cog)
        row.removeView(you)
        row.addView(you, Math.min(youPlace, row.childCount))
        for (before in befores) before.undo()
    }

    companion object {
        /** All in dp. */
        private const val HEIGHT = 56
        private const val PICTURE = 32
        private const val BUTTON = 40

        /** Names a view of an unrelated screen: tags need a resource id. */
        private val tagKey by lazy { Utils.getResId("view_premium_marketing_marketing_subtitle", "id") }

        private fun id(name: String) = Utils.getResId("tabs_host_bottom_nav_$name", "id")

        private val avatarId by lazy { id("user_avatar_presence_view") }

        private val controller by lazy {
            TabsHostBottomNavigationView::class.java.getDeclaredField("userAvatarPresenceViewController")
                .apply { isAccessible = true }
        }

        fun of(bar: View): UserArea? = if (tagKey == 0) null else bar.getTag(tagKey) as? UserArea

        /** The one [avatar] is in, or null for the pictures elsewhere, like on profiles. */
        fun around(avatar: View): UserArea? {
            if (avatar.id != avatarId) return null
            var parent = avatar.parent
            while (parent != null && parent !is TabsHostBottomNavigationView) parent = parent.parent
            return (parent as? View)?.let { of(it) }
        }

        /** Null when the tabs aren't laid out as expected. */
        fun make(bar: TabsHostBottomNavigationView): UserArea? {
            if (tagKey == 0) return null
            fun <T : View> part(name: String): T? = bar.findViewById(id(name))
            val made = UserArea(
                bar,
                part("tabs_container") ?: return null,
                part("user_settings_item") ?: return null,
                part("user_avatar_presence_view") ?: return null,
                part("home_item") ?: return null,
                listOf(
                    (part<View>("friends_item") ?: return null) to NavigationTab.FRIENDS,
                    (part<View>("search_item") ?: return null) to null,
                    (part<View>("mentions_item") ?: return null) to NavigationTab.MENTIONS,
                ),
            )
            bar.setTag(tagKey, made)
            made.dress()
            // Has the picture's state sent again, for the name and status.
            (controller.get(bar) as? UserAvatarPresenceViewController)?.bind()
            return made
        }
    }
}
