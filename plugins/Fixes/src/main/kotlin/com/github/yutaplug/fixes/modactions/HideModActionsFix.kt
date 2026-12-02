package com.github.yutaplug.fixes.modactions

import android.content.Context
import android.view.View
import android.view.ViewGroup
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.widgets.user.profile.UserProfileAdminView
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption

/**
 * Hides moderation buttons from profiles: Manage User, Timeout, Kick and Ban in servers, and Remove From Group in
 * group DMs (the same button as Kick there). They're shown by `UserProfileAdminView.updateView`, after the profile
 * has shown or hidden their card; when every button of the card ends up hidden, the card goes too, and so does the
 * server section around it when it has no roles to show either.
 */
internal class HideModActionsFix :
    Fix(
        "HideModActions",
        "Hide moderation buttons",
        "Hides moderation buttons from profiles, like Kick and Ban, so you don't tap one by accident. Choose which " +
            "in its options.",
    ) {
    private val manageUser = option("hideModManageUser", "Manage User")
    private val timeout = option("hideModTimeout", "Timeout")
    private val kick = option("hideModKick", "Kick")
    private val ban = option("hideModBan", "Ban")
    private val removeFromGroup = FixOption(
        "hideModRemoveFromGroup",
        "Remove From Group",
        "Hides Remove From Group from the profiles of people in your group DMs.",
        true,
    )

    override val fixOptions get() = listOf(manageUser, timeout, kick, ban, removeFromGroup)

    /** Read each time a profile is shown. */
    override fun onOptionChanged(option: FixOption) {}

    private fun option(key: String, button: String) =
        FixOption(key, button, "Hides $button from the profiles of server members.", true)

    /** Every button of the card, voice ones included, to tell whether any is left. */
    private val buttonNames = listOf(
        "user_profile_admin_edit_member",
        "user_profile_admin_disable_communication",
        "user_profile_admin_server_mute",
        "user_profile_admin_server_deafen",
        "user_profile_admin_server_move",
        "user_profile_admin_server_disconnect",
        "user_profile_admin_kick",
        "user_profile_admin_ban",
    )

    override fun start(context: Context) {
        patcher.patch(
            UserProfileAdminView::class.java.getDeclaredMethod("updateView", UserProfileAdminView.ViewState::class.java),
            Hook { call ->
                val view = call.thisObject as View
                val state = call.args[0] as UserProfileAdminView.ViewState
                try {
                    hide(view, "user_profile_admin_edit_member", manageUser)
                    hide(view, "user_profile_admin_disable_communication", timeout)
                    hide(view, "user_profile_admin_kick", if (state.isMultiUserDM) removeFromGroup else kick)
                    hide(view, "user_profile_admin_ban", ban)
                    if (buttonNames.none { view.findViewById<View>(Utils.getResId(it, "id"))?.visibility == View.VISIBLE }) {
                        hideCard(view)
                    }
                } catch (e: Throwable) {
                    logger.error("Couldn't hide the moderation buttons", e)
                }
            },
        )
    }

    private fun hide(view: View, name: String, option: FixOption) {
        if (isOptionOn(option)) view.findViewById<View>(Utils.getResId(name, "id"))?.visibility = View.GONE
    }

    private fun hideCard(view: View) {
        view.visibility = View.GONE
        val card = view.parent as? View ?: return
        card.visibility = View.GONE
        val section = card.parent as? ViewGroup ?: return
        val roles = section.findViewById<View>(Utils.getResId("user_sheet_roles_list", "id"))
        if (roles == null || roles.visibility != View.VISIBLE) section.visibility = View.GONE
    }

    override fun stop(context: Context) {}
}
