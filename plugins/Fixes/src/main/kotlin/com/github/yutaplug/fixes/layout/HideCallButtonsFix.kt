package com.github.yutaplug.fixes.layout

import android.content.Context
import android.view.Menu
import android.view.View
import androidx.fragment.app.Fragment
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.views.channelsidebar.PrivateChannelSideBarActionsView
import com.discord.widgets.friends.WidgetFriendsListAdapter
import com.discord.widgets.user.usersheet.WidgetUserSheet
import com.discord.widgets.user.usersheet.WidgetUserSheetViewModel
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption
import java.util.Collections
import java.util.WeakHashMap

/**
 * Hides the buttons that start a voice or video call, in each place chosen on the options page. Each is hidden right
 * after Discord sets it up, since Discord shows them again whenever it redraws:
 *  - the DM's top bar: the toolbar menu's start call and video items (`WidgetHomeHeaderManager`'s configure action).
 *    Leave call, shown while in one, stays.
 *  - the DM's member list: the Call and Video buttons on top (`PrivateChannelSideBarActionsView.a`).
 *  - the profile sheet: the Call and Video buttons next to Message (`WidgetUserSheet.configureUI`).
 *  - the friends list: each friend's call button (`WidgetFriendsListAdapter.ItemUser.onConfigure`).
 */
internal class HideCallButtonsFix :
    Fix(
        "HideCallButtons",
        "Hide call buttons",
        "Hides the voice and video call buttons. Choose where in the options: a DM's top bar, its member list, " +
            "profiles and the friends list.",
    ) {
    override val alsoReplaces get() = listOf("LayoutController")

    private val inHeader = FixOption("hideCallsDmHeader", "DM top bar", "The call and video buttons at the top of a DM. Also in Hide top bar items.", true)
    private val inMembers = FixOption("hideCallsDmMembers", "DM member list", "The Call and Video buttons above a DM's member list. Also in Hide member list buttons.", true)
    private val inProfile = FixOption("hideCallsProfile", "Profiles", "The Call and Video buttons on someone's profile.", true)
    private val inFriends = FixOption("hideCallsFriends", "Friends list", "The call button next to each friend.", true)

    override val fixOptions get() = listOf(inHeader, inMembers, inProfile, inFriends)

    /** The buttons hidden above a DM's member list, which Discord never shows again itself. Weak, they belong to their screens. */
    private val memberButtons: MutableSet<View> = Collections.newSetFromMap(WeakHashMap())

    override fun start(context: Context) {
        if (isOptionOn(inHeader)) hideInHeader()
        if (isOptionOn(inMembers)) hideInMembers()
        if (isOptionOn(inProfile)) hideInProfile()
        if (isOptionOn(inFriends)) hideInFriends()
    }

    override fun stop(context: Context) {
        for (button in ArrayList(memberButtons)) button.visibility = View.VISIBLE
        memberButtons.clear()
    }

    private fun hideInHeader() {
        val startCall = Utils.getResId("menu_chat_start_call", "id")
        val startVideo = Utils.getResId("menu_chat_start_video_call", "id")
        val configure = Class.forName("com.discord.widgets.home.WidgetHomeHeaderManager\$getOnConfigureAction\$1")
        // Its typed call(Menu) and the call(Object) bridge Action1 calls: either may be the one that runs.
        for (method in configure.declaredMethods) {
            if (method.name != "call") continue
            patcher.patch(
                method,
                Hook { call ->
                    val menu = call.args[0] as? Menu ?: return@Hook
                    menu.findItem(startCall)?.isVisible = false
                    menu.findItem(startVideo)?.isVisible = false
                },
            )
        }
    }

    private fun hideInMembers() {
        val callButton = Utils.getResId("private_channel_sidebar_actions_call", "id")
        val videoButton = Utils.getResId("private_channel_sidebar_actions_video", "id")
        val setUp = PrivateChannelSideBarActionsView::class.java.declaredMethods.first { it.name == "a" && it.parameterTypes.size == 5 }
        patcher.patch(
            setUp,
            Hook { call ->
                val actions = call.thisObject as View
                for (id in intArrayOf(callButton, videoButton)) {
                    val button = actions.findViewById<View>(id) ?: continue
                    button.visibility = View.GONE
                    memberButtons.add(button)
                }
            },
        )
    }

    private fun hideInProfile() {
        val callButton = Utils.getResId("user_sheet_call_action_button", "id")
        val videoButton = Utils.getResId("user_sheet_video_action_button", "id")
        patcher.patch(
            WidgetUserSheet::class.java.getDeclaredMethod("configureUI", WidgetUserSheetViewModel.ViewState::class.java),
            Hook { call ->
                val sheet = (call.thisObject as Fragment).view ?: return@Hook
                sheet.findViewById<View>(callButton)?.visibility = View.GONE
                sheet.findViewById<View>(videoButton)?.visibility = View.GONE
            },
        )
    }

    private fun hideInFriends() {
        val callButton = Utils.getResId("friends_list_item_call_button", "id")
        // The typed onConfigure and its bridge from the generic view holder.
        for (method in WidgetFriendsListAdapter.ItemUser::class.java.declaredMethods) {
            if (method.name != "onConfigure") continue
            patcher.patch(
                method,
                Hook { call ->
                    val row = (call.thisObject as WidgetFriendsListAdapter.ItemUser).itemView
                    row.findViewById<View>(callButton)?.visibility = View.GONE
                },
            )
        }
    }
}
