package com.github.yutaplug.fixes.tabletlayout

import android.animation.ValueAnimator
import android.content.res.Configuration
import android.content.res.Resources
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.discord.panels.OverlappingPanelsLayout
import com.discord.panels.PanelState
import com.discord.stores.StoreStream
import com.github.yutaplug.fixes.ThemeUi
import java.util.WeakHashMap

/**
 * A home screen whose lists are next to the chat instead of under it: the channel list always, the member list while
 * it's turned on. For Discord both count as closed the whole time, which is when it marks messages as read, keeps the
 * keyboard open and plays the chat's media. Only the member list itself knows better ([MemberPanel]).
 *
 * Kept in [all] by its [panels], which hold it too (in a tag on them), so it goes with them.
 */
internal class DockedPanels private constructor(
    private val panels: OverlappingPanelsLayout,
    widths: Widths,
    showMembers: Boolean,
) {
    /**
     * How a [window] is shared, all in dp. As it gets smaller, the chat shrinks to [CHAT] first, then the channel list
     * to [LIST], then the member list, whose names and buttons get cut off soonest. In the end the chat gets what's left.
     */
    private class Widths(window: Int) {
        val list: Int
        val members: Int

        /** With both lists open. */
        val chat: Int

        init {
            val spare = window - CHAT - 2 * GAP - LIST - MEMBERS
            members = MEMBERS + within(spare, -32, 68)
            list = LIST + if (spare < 0) within(spare + 32, -20, 0) else within(spare - 68, 0, 50)
            chat = window - list - members - 2 * GAP
        }

        private fun within(value: Int, least: Int, most: Int) = Math.max(least, Math.min(most, value))
    }

    private val list = panels.getChildAt(0)
    private val chat = panels.getChildAt(1)
    private val members = panels.getChildAt(2)

    private val gap = ThemeUi.dp(panels.context, GAP)
    private val listWidth = ThemeUi.dp(panels.context, widths.list)
    private val membersWidth = ThemeUi.dp(panels.context, widths.members)

    /** Whether the member list takes so much of the chat that messages have to be made for the width it leaves. */
    private val tight = widths.chat < COMFORTABLE

    private var membersWanted = showMembers

    /** Discord has no member list for some channels. */
    private var membersLocked = false

    /** Whether the home screen is the open tab. The others take the chat's place. */
    private var chatShown = true

    /** Where what's next to the channel list starts. */
    val listEnd get() = listWidth + gap

    /** How wide the tabs below the channel list are. */
    val barWidth get() = listWidth

    private fun membersShown() = membersWanted && !membersLocked

    /** Puts everything in its place. Runs when something changed, never while scrolling or drawing. */
    fun place() {
        if (panels.width == 0) return
        val shown = membersShown()
        setWidth(list, listWidth)
        setWidth(members, membersWidth)
        val params = chat.layoutParams as ViewGroup.MarginLayoutParams
        val end = if (shown) membersWidth + gap else 0
        if (params.marginStart != listEnd || params.marginEnd != end) {
            params.marginStart = listEnd
            params.marginEnd = end
            chat.layoutParams = params
        }
        list.visibility = View.VISIBLE
        chat.visibility = if (chatShown) View.VISIBLE else View.INVISIBLE
        members.visibility = if (chatShown && shown) View.VISIBLE else View.INVISIBLE
        MemberPanel.show(shown)
        if (tight) fitMessages(panels.width - listEnd - end)
    }

    /** Pictures made for the chat without the member list are cut off next to it. */
    private fun fitMessages(width: Int) {
        if (chatWidth == width) return
        chatWidth = width
        // A list can't change its rows during a layout.
        panels.post { chat.findViewById<RecyclerView>(messagesId)?.adapter?.notifyDataSetChanged() }
    }

    private fun setWidth(view: View, width: Int) {
        if (view.layoutParams.width == width) return
        view.layoutParams.width = width
        view.requestLayout()
    }

    fun showChat(shown: Boolean) {
        chatShown = shown
        place()
    }

    fun lockMembers(locked: Boolean) {
        if (membersLocked == locked) return
        membersLocked = locked
        place()
    }

    /** Returns whether they show now, or null when this channel has none. */
    fun toggleMembers(): Boolean? {
        if (membersLocked) return null
        membersWanted = !membersWanted
        place()
        return membersWanted
    }

    /** Discord may have opened a list already, when this comes after it has set up the screen. */
    private fun close() {
        (animator.get(panels) as? ValueAnimator)?.cancel()
        animationEnd.setFloat(panels, 0f)
        selected.set(panels, OverlappingPanelsLayout.Panel.CENTER)
        listLock.set(panels, OverlappingPanelsLayout.LockState.UNLOCKED)
        listState.set(panels, PanelState.a.a)
        membersState.set(panels, PanelState.a.a)
        chat.translationX = 0f
        chat.alpha = 1f
        chat.elevation = 0f
        chat.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        val navigation = StoreStream.getNavigation()
        navigation.setLeftPanelState(PanelState.a.a)
        navigation.setRightPanelState(PanelState.a.a)
    }

    /** Discord sets the panels up in their first layout: their widths, and both lists hidden. */
    private fun follow() {
        // Before that, so the chat is never laid out over the whole screen.
        val params = chat.layoutParams as ViewGroup.MarginLayoutParams
        params.marginStart = listEnd
        chat.layoutParams = params
        if (center.get(panels) != null) {
            place()
            return
        }
        panels.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
            override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
                if (center.get(panels) == null) return
                panels.removeOnLayoutChangeListener(this)
                list.visibility = View.VISIBLE
                // Views can't change their sizes during a layout.
                panels.post { if (of(panels) === this@DockedPanels) place() }
            }
        })
    }

    companion object {
        /** In dp. The channel list goes from what Discord makes it on small phones to what it is on big screens. */
        private const val LIST = 310
        private const val MEMBERS = 232
        private const val CHAT = 320
        private const val GAP = 8

        /** From here on, in dp, the chat's messages look the same with and without the member list. */
        private const val COMFORTABLE = 360

        /** From here on a window is a tablet's. Phones on their side are wide enough, but not this high. */
        private const val MIN_WIDTH = 720
        private const val MIN_HEIGHT = 480

        private val type = OverlappingPanelsLayout::class.java

        private fun field(name: String) = type.getDeclaredField(name).apply { isAccessible = true }

        private val animator by lazy { field("centerPanelXAnimator") }
        private val animationEnd by lazy { field("centerPanelAnimationEndX") }
        private val selected by lazy { field("selectedPanel") }
        private val listLock by lazy { field("startPanelLockState") }
        private val listState by lazy { field("startPanelState") }
        private val membersState by lazy { field("endPanelState") }
        private val center by lazy { field("centerPanel") }

        private val panelsId by lazy { Utils.getResId("overlapping_panels", "id") }
        private val messagesId by lazy { Utils.getResId("chat_list_recycler", "id") }

        /** Names a view of an unrelated screen: tags need a resource id. */
        private val tagKey by lazy { Utils.getResId("view_premium_marketing_marketing_subtitle", "id") }

        /** The panels that are docked. What's docked is in their tag, as it holds them. */
        private val all = WeakHashMap<View, Boolean>()

        /** How wide the chat is at least while it's docked, or 0. Only in small windows it changes with the member list. */
        private var chatWidth = 0

        val isDocked get() = chatWidth != 0

        /** Upright windows keep Discord's own layout: next to both lists, hardly any chat would be left. */
        fun isTablet(resources: Resources): Boolean {
            val window = resources.configuration
            return window.orientation == Configuration.ORIENTATION_LANDSCAPE &&
                window.screenWidthDp >= MIN_WIDTH && window.screenHeightDp >= MIN_HEIGHT
        }

        /** How much of the window's width messages have. */
        fun chatWidth(resources: Resources): Int {
            val window = resources.displayMetrics.widthPixels
            return if (chatWidth == 0) window else Math.min(chatWidth, window)
        }

        fun of(panels: View): DockedPanels? = if (all.containsKey(panels)) panels.getTag(tagKey) as? DockedPanels else null

        /** The docked panels of the home screen that has [root], or null. */
        fun inside(root: View?): DockedPanels? {
            if (all.isEmpty()) return null
            return of(root?.findViewById<View>(panelsId) ?: return null)
        }

        /** Whether the tabs' [bar] is below a docked channel list. */
        fun hasBar(bar: View) = inside(bar.parent as? View) != null

        fun panelsIn(root: View) = root.findViewById<View>(panelsId) as? OverlappingPanelsLayout

        /** [showMembers] is what was picked last, or null for whatever fits. */
        fun dock(panels: OverlappingPanelsLayout, showMembers: Boolean?): DockedPanels? {
            of(panels)?.let { return it }
            if (tagKey == 0 || panels.childCount != 3) return null
            val context = panels.context
            val window = panels.resources.displayMetrics.widthPixels
            val widths = Widths((window / panels.resources.displayMetrics.density).toInt())
            val open = showMembers ?: (widths.chat >= COMFORTABLE + 120)
            val besideMembers = open || widths.chat >= COMFORTABLE
            val beside = widths.list + GAP + if (besideMembers) widths.members + GAP else 0
            chatWidth = window - ThemeUi.dp(context, beside)
            val docked = DockedPanels(panels, widths, open)
            all[panels] = true
            panels.setTag(tagKey, docked)
            docked.close()
            docked.follow()
            return docked
        }

        /** The window isn't a tablet's anymore, or this was turned off. */
        fun forget() {
            for (panels in ArrayList(all.keys)) panels?.setTag(tagKey, null)
            all.clear()
            chatWidth = 0
            MemberPanel.show(false)
        }
    }
}
