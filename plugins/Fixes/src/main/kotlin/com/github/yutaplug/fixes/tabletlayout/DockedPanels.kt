package com.github.yutaplug.fixes.tabletlayout

import android.animation.ValueAnimator
import android.content.res.Resources
import android.view.View
import android.view.ViewGroup
import com.aliucord.Utils
import com.discord.panels.OverlappingPanelsLayout
import com.discord.panels.PanelState
import com.discord.stores.StoreStream
import com.github.yutaplug.fixes.ThemeUi
import java.util.WeakHashMap

/**
 * A home screen whose lists are next to the chat instead of under it: the channel list always, the member list while
 * it's turned on. For Discord both count as closed the whole time, which is when it marks messages as read, keeps the
 * keyboard open and plays the chat's media.
 *
 * Kept in [all] by its [panels], which hold it too (in a tag on them), so it goes with them.
 */
internal class DockedPanels private constructor(private val panels: OverlappingPanelsLayout, showMembers: Boolean) {
    private val list = panels.getChildAt(0)
    private val chat = panels.getChildAt(1)
    private val members = panels.getChildAt(2)

    private val gap = ThemeUi.dp(panels.context, GAP)
    private val listWidth = ThemeUi.dp(panels.context, LIST)
    private val membersWidth = ThemeUi.dp(panels.context, MEMBERS)
    private val smallestChat = ThemeUi.dp(panels.context, CHAT)

    private var membersWanted = showMembers

    /** Discord has no member list for some channels. */
    private var membersLocked = false

    /** Whether the home screen is the open tab. The others take the chat's place. */
    private var chatShown = true

    /** Where what's next to the channel list starts. */
    val listEnd get() = listWidth + gap

    /** How wide the tabs below the channel list are. */
    val barWidth get() = listWidth

    /** Whether there's no room for all three, so the chat is over the channel list while the member list is open. */
    val coversList get() = membersShown() && chatStart() < listEnd

    /** Whether the member list fits next to both. */
    private fun hasRoom() = panels.width - listEnd - membersWidth - gap >= smallestChat

    private fun membersShown() = membersWanted && !membersLocked

    private fun chatStart(): Int {
        if (!membersShown()) return listEnd
        return Math.max(0, Math.min(listEnd, panels.width - membersWidth - gap - smallestChat))
    }

    /** Puts everything in its place. Runs when something changed, never while scrolling or drawing. */
    fun place() {
        if (panels.width == 0) return
        val shown = membersShown()
        setWidth(list, listWidth)
        setWidth(members, membersWidth)
        val params = chat.layoutParams as ViewGroup.MarginLayoutParams
        val start = if (chatShown) chatStart() else listEnd
        val end = if (shown) membersWidth + gap else 0
        if (params.marginStart != start || params.marginEnd != end) {
            params.marginStart = start
            params.marginEnd = end
            chat.layoutParams = params
        }
        list.visibility = View.VISIBLE
        chat.visibility = if (chatShown) View.VISIBLE else View.INVISIBLE
        members.visibility = if (chatShown && shown) View.VISIBLE else View.INVISIBLE
        bar()?.visibility = if (chatShown && coversList) View.INVISIBLE else View.VISIBLE
    }

    private fun setWidth(view: View, width: Int) {
        if (view.layoutParams.width == width) return
        view.layoutParams.width = width
        view.requestLayout()
    }

    private fun bar(): View? = panels.rootView.findViewById(barId)

    fun showChat(shown: Boolean) {
        chatShown = shown
        place()
    }

    fun lockMembers(locked: Boolean) {
        if (membersLocked == locked) return
        membersLocked = locked
        place()
    }

    /** Returns whether they show now, or null when that isn't worth remembering, as it hides the channel list. */
    fun toggleMembers(): Boolean? {
        if (membersLocked) return null
        membersWanted = !membersWanted
        place()
        return if (hasRoom()) membersWanted else null
    }

    /** Gives the channel list its place back. */
    fun uncoverList(): Boolean {
        if (!coversList) return false
        membersWanted = false
        place()
        return true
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
        /** All in dp. The list is as wide as Discord makes it on big screens. */
        private const val LIST = 360
        private const val MEMBERS = 300
        private const val CHAT = 360
        private const val GAP = 8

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
        private val barId by lazy { Utils.getResId("widget_tabs_host_bottom_navigation_view", "id") }

        /** Names a view of an unrelated screen: tags need a resource id. */
        private val tagKey by lazy { Utils.getResId("view_premium_marketing_marketing_subtitle", "id") }

        /** The panels that are docked. What's docked is in their tag, as it holds them. */
        private val all = WeakHashMap<View, Boolean>()

        /** How wide the chat is at least while it's docked, or 0. The same with and without the member list. */
        private var chatWidth = 0

        val isDocked get() = chatWidth != 0

        fun isTablet(resources: Resources): Boolean {
            val window = resources.configuration
            return window.screenWidthDp >= MIN_WIDTH && window.screenHeightDp >= MIN_HEIGHT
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
            val window = panels.resources.displayMetrics.widthPixels
            val left = window - ThemeUi.dp(panels.context, LIST + MEMBERS + 2 * GAP)
            chatWidth = Math.max(left, ThemeUi.dp(panels.context, CHAT))
            val fits = left >= ThemeUi.dp(panels.context, CHAT)
            val comfortable = left >= ThemeUi.dp(panels.context, CHAT + 120)
            val docked = DockedPanels(panels, fits && (showMembers ?: comfortable))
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
        }
    }
}
