package com.github.yutaplug.fixes.modernprofile

import android.content.Context
import android.graphics.drawable.ColorDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.stores.StoreStream
import com.discord.utilities.views.SimpleRecyclerAdapter
import com.discord.widgets.user.profile.UserProfileHeaderView
import com.discord.widgets.user.profile.UserProfileHeaderViewModel
import com.discord.widgets.user.usersheet.WidgetUserSheet
import com.discord.widgets.user.usersheet.WidgetUserSheetViewModel
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.profileboard.ProfileBoardFix
import com.github.yutaplug.fixes.statusbubble.StatusBubble
import com.google.android.flexbox.FlexboxLayout
import java.util.Collections
import java.util.WeakHashMap

/**
 * Parts of newer Discord's profiles. Under the name: the badges in one row ([BadgeStrip]), and the friends and servers
 * you have in common ([MutualsRow]), which open [MutualsSheet] and take the place of the two rows in Connections. Next
 * to the avatar: the custom status in a bubble ([StatusBubble]). The buttons get newer Discord's look
 * ([ProfileButtons], and [EditButtons] on your own profile), and the note is one row ([NoteCard]) that opens
 * [EditNotePage]. Always: no line above the buttons, and one background color for the whole profile.
 */
internal class ModernProfileFix :
    Fix(
        "ModernProfile",
        "Modern profiles",
        "Profiles look more like in newer Discord: mutual friends and servers, and the badges, are under the name, the " +
            "custom status is in a bubble, the buttons are rounded, and notes have their own screen. Pick which in its options.",
    ) {
    private val mutuals = FixOption(
        "modernProfileMutuals",
        "Mutuals under the name",
        "Your mutual friends and servers are under the name instead of in Connections. Tap them to see who and which.",
        true,
    )
    private val mutualLines = FixOption(
        "modernProfileMutualLines",
        "Mutual servers below mutual friends",
        "Each has a line of its own with its pictures, so they don't get cut off next to badges on the right.",
        false,
    )
    private val badges = FixOption(
        "modernProfileBadges",
        "Badges under the name",
        "The badges are in a row under the name instead of on the right.",
        true,
    )

    /** The same option as in Profile board and wishlist, which makes the tabs. */
    private val tabs = FixOption(
        ProfileBoardFix.MODERN_TABS,
        ProfileBoardFix.MODERN_TABS_TITLE,
        "${ProfileBoardFix.MODERN_TABS_ABOUT} The same option as in Profile board and wishlist.",
        true,
        ProfileBoardFix.ID,
        onlyValue = true,
    )

    private val bubble = FixOption(
        "modernProfileStatus",
        "Status bubble",
        "The custom status is in a bubble next to the avatar instead of under the name. Tap a long one to see all " +
            "of it, or your own to set or change it.",
        true,
    )

    private val buttons = FixOption(
        "modernProfileButtons",
        "Newer buttons",
        "The buttons under the name are rounded, also the edit ones on your own profile, and one Call button asks if you " +
            "want a voice or a video call.",
        true,
    )

    private val notes = FixOption(
        "modernProfileNote",
        "Newer notes",
        "Your note is one row, and tapping it opens a screen to edit it.",
        true,
    )

    override val fixOptions get() = listOf(mutuals, mutualLines, badges, bubble, buttons, notes, tabs)

    override fun blockedReason(option: FixOption): String? {
        if (option === mutualLines) return if (isOptionOn(mutuals)) null else "Turn on Mutuals under the name first."
        if (option !== tabs || plugin.ownerOf(option)?.let { plugin.isFixActive(it) } == true) return null
        return "Turn on Profile board and wishlist in Backports first, which adds the tabs."
    }

    private val nameWrapId by lazy { Utils.getResId("user_profile_header_name_wrap", "id") }
    private val statusId by lazy { Utils.getResId("user_profile_header_custom_status", "id") }
    private val badgeListId by lazy { Utils.getResId("user_profile_header_badges_recycler", "id") }
    private val sheetHeaderId by lazy { Utils.getResId("user_sheet_profile_header_view", "id") }
    private val connectionsHeaderId by lazy { Utils.getResId("user_sheet_connections_header", "id") }
    private val connectionsId by lazy { Utils.getResId("user_sheet_connections_view", "id") }
    private val mutualServersId by lazy { Utils.getResId("user_profile_connections_mutual_guilds_item", "id") }
    private val mutualFriendsId by lazy { Utils.getResId("user_profile_connections_mutual_friends_item", "id") }

    /** What Discord's own badge list shows. */
    private val badgeData by lazy {
        SimpleRecyclerAdapter::class.java.getDeclaredField("data").apply { isAccessible = true }
    }

    /** The headers with something of this fix in them. */
    private val headers: MutableSet<View> = Collections.newSetFromMap(WeakHashMap())

    private val dividerId by lazy { Utils.getResId("user_sheet_profile_actions_divider", "id") }
    private val editRowId by lazy { Utils.getResId("user_sheet_profile_edit_container", "id") }
    private val buttonRowId by lazy { Utils.getResId("user_sheet_profile_actions_container", "id") }

    /** Null while the buttons keep Discord's own look. */
    private var profileButtons: ProfileButtons? = null
    private var editButtons: EditButtons? = null
    private val buttonRows: MutableSet<LinearLayout> = Collections.newSetFromMap(WeakHashMap())

    /** Null while the note keeps Discord's own box. */
    private var noteCard: NoteCard? = null
    private val noteCards: MutableSet<ViewGroup> = Collections.newSetFromMap(WeakHashMap())

    override fun start(context: Context) {
        noteCard = if (isOptionOn(notes)) NoteCard(resources) else null
        if (isOptionOn(badges)) moveBadges()
        if (isOptionOn(mutuals)) moveMutuals()
        if (isOptionOn(bubble)) moveStatus()
        changeButtons()
    }

    override fun stop(context: Context) {
        MutualFriends.stop()
        for (card in ArrayList(noteCards)) noteCard?.undo(card)
        noteCards.clear()
        noteCard = null
        for (row in ArrayList(buttonRows)) {
            profileButtons?.undo(row)
            (row.parent as? View)?.findViewById<FlexboxLayout>(editRowId)?.let { editButtons?.undo(it) }
            // The content, its frame and the sheet's own view.
            (row.parent?.parent?.parent as? View)?.let { root ->
                val shadow = ThemeUi.resourceId("uikit_elevation_low", "dimen")
                if (shadow != 0 && root.background is ColorDrawable) setShadow(root, root.resources.getDimension(shadow))
                paintSheet(root, "colorBackgroundSecondary")
            }
            if (row.visibility == View.VISIBLE) (row.parent as? View)?.findViewById<View>(dividerId)?.visibility = View.VISIBLE
        }
        buttonRows.clear()
        profileButtons = null
        editButtons = null
        for (header in ArrayList(headers)) {
            for (tag in listOf(BADGES, MUTUALS)) {
                header.findViewWithTag<View>(tag)?.let { (it.parent as? ViewGroup)?.removeView(it) }
            }
            header.findViewById<View>(badgeListId)?.visibility = View.VISIBLE
            // The one in the settings is Status bubble in settings' own.
            if (header.id == sheetHeaderId) StatusBubble.removeFrom(header)
        }
        headers.clear()
    }

    private fun changeButtons() {
        profileButtons = if (isOptionOn(buttons)) ProfileButtons(resources) else null
        editButtons = if (isOptionOn(buttons)) EditButtons(resources) else null
        patcher.patch(
            WidgetUserSheet::class.java.getDeclaredMethod("configureUI", WidgetUserSheetViewModel.ViewState::class.java),
            Hook { call ->
                try {
                    val sheet = call.thisObject as WidgetUserSheet
                    val root = sheet.view ?: return@Hook
                    paintSheet(root, "colorBackgroundTertiary")
                    setShadow(root, 0f)
                    val state = call.args[0] as? WidgetUserSheetViewModel.ViewState.Loaded ?: return@Hook
                    noteCard?.show(root, state)?.let { noteCards.add(it) }
                    root.findViewById<View>(dividerId)?.visibility = View.GONE
                    val row = root.findViewById<LinearLayout>(buttonRowId) ?: return@Hook
                    buttonRows.add(row)
                    root.findViewById<FlexboxLayout>(editRowId)?.let { editButtons?.apply(it) }
                    profileButtons?.apply(row) { CallSheet.open(sheet, resources) }
                } catch (e: Throwable) {
                    logger.error("Couldn't change the profile's buttons or note", e)
                }
            },
        )
    }

    /**
     * Below the buttons, 126.21's sheet has another color than its header, `colorBackgroundSecondary`; newer Discord's
     * is all one color. A profile's own colors (Profile effects) are a gradient, which stays.
     */
    private fun paintSheet(root: View, attribute: String) {
        val before = root.background as? ColorDrawable ?: return
        val color = ThemeUi.color(root.context, attribute, before.color)
        if (before.color != color) root.setBackgroundColor(color)
    }

    /** The header and the buttons under it cast a shadow on what's below, which looks like a line on one color. */
    private fun setShadow(root: View, height: Float) {
        (root.findViewById<View>(sheetHeaderId)?.parent as? View)?.elevation = height
        root.findViewById<View>(editRowId)?.elevation = height
        root.findViewById<View>(buttonRowId)?.elevation = height
    }

    private fun moveStatus() {
        patcher.patch(
            UserProfileHeaderView::class.java
                .getDeclaredMethod("updateViewState", UserProfileHeaderViewModel.ViewState.Loaded::class.java),
            Hook { call ->
                val header = call.thisObject as UserProfileHeaderView
                if (header.id != sheetHeaderId) return@Hook
                try {
                    showStatus(header, call.args[0] as UserProfileHeaderViewModel.ViewState.Loaded)
                } catch (e: Throwable) {
                    logger.error("Couldn't show the status bubble", e)
                }
            },
        )
    }

    private fun showStatus(header: UserProfileHeaderView, state: UserProfileHeaderViewModel.ViewState.Loaded) {
        val mine = state.user.id == StoreStream.getUsers().me.id
        val shown = StatusBubble.of(header) ?: StatusBubble.addTo(header, "colorBackgroundTertiary")?.also {
            it.pushNameDown()
            if (mine) it.editOnTap(logger) else it.openOnTap()
            headers.add(header)
        } ?: return
        val hasStatus = shown.show(header, state)
        if (!hasStatus && mine) shown.showPrompt(plugin)
        shown.visibility = if (hasStatus || mine) View.VISIBLE else View.GONE
        // Under the name, they aren't in its way.
        if (!isOptionOn(badges)) shown.makeRoomForBadges(header)
    }

    private fun moveBadges() {
        patcher.patch(
            UserProfileHeaderView::class.java
                .getDeclaredMethod("updateViewState", UserProfileHeaderViewModel.ViewState.Loaded::class.java),
            Hook { call ->
                try {
                    showBadges(call.thisObject as View)
                } catch (e: Throwable) {
                    logger.error("Couldn't move the badges", e)
                }
            },
        )
    }

    private fun showBadges(header: View) {
        val list = header.findViewById<RecyclerView>(badgeListId) ?: return
        val adapter = list.adapter as? SimpleRecyclerAdapter<*, *> ?: return
        val names = header.findViewById<LinearLayout>(nameWrapId) ?: return
        val strip = header.findViewWithTag<BadgeStrip>(BADGES) ?: BadgeStrip(header.context).also {
            it.tag = BADGES
            add(names, it, header.findViewWithTag(MUTUALS), 8)
            headers.add(header)
        }
        @Suppress("UNCHECKED_CAST")
        strip.show(adapter as RecyclerView.Adapter<RecyclerView.ViewHolder>, badgeData.get(adapter) as? List<*> ?: emptyList<Any>())
        // Kept, as it's what Discord and other plugins fill in, and the names end where it starts.
        list.visibility = View.GONE
    }

    private fun moveMutuals() {
        MutualFriends.start(this)
        patcher.patch(
            WidgetUserSheet::class.java.getDeclaredMethod("configureUI", WidgetUserSheetViewModel.ViewState::class.java),
            Hook { call ->
                val state = call.args[0] as? WidgetUserSheetViewModel.ViewState.Loaded ?: return@Hook
                try {
                    showMutuals(call.thisObject as WidgetUserSheet, state)
                } catch (e: Throwable) {
                    logger.error("Couldn't move the mutual friends and servers", e)
                }
            },
        )
    }

    private fun showMutuals(sheet: WidgetUserSheet, state: WidgetUserSheetViewModel.ViewState.Loaded) {
        val root = sheet.view ?: return
        val header = root.findViewById<View>(sheetHeaderId) ?: return
        val before = header.findViewWithTag<MutualsRow>(MUTUALS)
        val connections = state.connectionsViewState
        // Not on your own profile, nor on Discord's.
        if (!connections.showMutualGuildsAndFriends) {
            before?.visibility = View.GONE
            return
        }
        val userId = state.user.id
        val friends = MutualFriends.of(userId)
        // Another plugin may have asked for the profile in its own way: then Discord's rows are the only way to see them.
        if (state.profileLoaded && friends == null) {
            before?.visibility = View.GONE
            return
        }
        hideDiscordsRows(sheet, root, connections.connectedAccountItems.isEmpty())
        if (friends == null) return
        val names = header.findViewById<LinearLayout>(nameWrapId) ?: return
        val row = before ?: MutualsRow(header.context, isOptionOn(mutualLines)).also {
            it.tag = MUTUALS
            add(names, it, null, 2)
            headers.add(header)
        }
        row.open = { servers -> MutualsSheet.open(sheet.parentFragmentManager, userId, servers) }
        row.show(friends, state.userProfile.d() ?: emptyList())
    }

    /** Discord shows them again each time it sets the sheet up. Without them the section may have nothing in it. */
    private fun hideDiscordsRows(sheet: WidgetUserSheet, root: View, empty: Boolean) {
        val section = root.findViewById<View>(connectionsId) ?: return
        section.findViewById<View>(mutualServersId)?.visibility = View.GONE
        section.findViewById<View>(mutualFriendsId)?.visibility = View.GONE
        if (!empty) return
        section.visibility = View.GONE
        val title = root.findViewById<View>(connectionsHeaderId) ?: return
        title.visibility = View.GONE
        // The profile opens as high as this title's end, which a hidden one doesn't have: up to what's above it instead.
        val content = title.parent as? ViewGroup ?: return
        var above = content.indexOfChild(title) - 1
        while (above >= 0 && content.getChildAt(above).visibility != View.VISIBLE) above--
        if (above >= 0) sheet.setPeekHeightBottomView(content.getChildAt(above))
    }

    /** Puts [view] [above] another one of this fix's, or above the custom status, which is last. */
    private fun add(names: LinearLayout, view: View, above: View?, topMargin: Int) {
        val next = names.indexOfChild(above ?: names.findViewById(statusId))
        val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        params.topMargin = ThemeUi.dp(names.context, topMargin)
        names.addView(view, if (next < 0) names.childCount else next, params)
    }

    private companion object {
        const val BADGES = "fixes_modern_badges"
        const val MUTUALS = "fixes_modern_mutuals"
    }
}
