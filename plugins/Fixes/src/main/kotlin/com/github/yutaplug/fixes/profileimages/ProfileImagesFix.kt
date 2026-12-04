package com.github.yutaplug.fixes.profileimages

import android.content.Context
import android.view.View
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.models.user.User
import com.discord.player.MediaType
import com.discord.utilities.icon.IconUtils
import com.discord.widgets.media.WidgetMedia
import com.discord.widgets.user.profile.UserProfileHeaderView
import com.discord.widgets.user.profile.UserProfileHeaderViewModel
import com.github.yutaplug.fixes.Fix
import java.lang.reflect.Method

/**
 * In 126.21 a profile's avatar and banner do nothing when tapped (the banner only toggles its animation with reduced
 * motion on). Tapping either now opens it at full size in Discord's own image viewer, the server profile's picture
 * when the person has one there.
 *
 * The listeners are set right after `UserProfileHeaderView.updateViewState`, which sets Discord's own each time; a
 * header that can be edited (your own profile in the settings) keeps Discord's, which open the editors.
 */
internal class ProfileImagesFix :
    Fix(
        "ViewProfileImages",
        "View profile pictures",
        "Tap the avatar or banner in someone's profile to see it in full screen.",
    ) {
    private val avatarId by lazy { Utils.getResId("large_avatar", "id") }
    private val bannerId by lazy { Utils.getResId("banner", "id") }

    override fun start(context: Context) {
        patcher.patch(
            UserProfileHeaderView::class.java.getDeclaredMethod(
                "updateViewState",
                UserProfileHeaderViewModel.ViewState.Loaded::class.java,
            ),
            Hook { call ->
                val state = call.args[0] as UserProfileHeaderViewModel.ViewState.Loaded
                if (state.editable) return@Hook
                val header = call.thisObject as View
                val title = state.user.username
                header.findViewById<View>(avatarId)?.let { view ->
                    val url = avatarUrl(state)
                    view.setOnClickListener { open(it.context, title, url) }
                }
                // Without a banner image the color strip keeps Discord's listener.
                val banner = bannerUrl(state) ?: return@Hook
                header.findViewById<View>(bannerId)?.setOnClickListener { open(it.context, title, banner) }
            },
        )
    }

    override fun stop(context: Context) {}

    /** The server avatar when there's one, else the account's, else the default avatar Discord gives the account. */
    private fun avatarUrl(state: UserProfileHeaderViewModel.ViewState.Loaded): String {
        val user = state.user
        val member = state.guildMember
        if (member != null && member.hasAvatar()) {
            IconUtils.INSTANCE.getForGuildMember(member.avatarHash, member.guildId, member.userId, LARGEST, true)
                ?.let { return it }
        }
        val hash = user.avatar
        if (hash != null && !hash.startsWith("data:")) {
            return IconUtils.getForUser(user.id, hash, null, true, LARGEST)
        }
        return "https://cdn.discordapp.com/embed/avatars/${defaultAvatarIndex(user)}.png"
    }

    /** Discord's default avatars: by discriminator for old usernames, by account id for the new ones (discriminator 0). */
    private fun defaultAvatarIndex(user: User): Long =
        if (user.discriminator != 0) (user.discriminator % 5).toLong() else (user.id ushr 22) % 6

    private fun bannerUrl(state: UserProfileHeaderViewModel.ViewState.Loaded): String? {
        val user = state.user
        val member = state.guildMember
        if (member != null && member.hasBanner()) {
            return IconUtils.INSTANCE.getForGuildMemberBanner(member.bannerHash, member.guildId, user.id, LARGEST, true)
        }
        val hash = state.banner
        if (hash == null || hash.isEmpty() || hash.startsWith("data:")) return null
        return IconUtils.INSTANCE.getForUserBanner(user.id, hash, LARGEST, true)
    }

    /** Discord's image viewer. Its public ways in take an attachment or embed, so its inner one is called. */
    private fun open(context: Context, title: String, url: String) {
        try {
            val (companion, launch) = viewer
            launch.invoke(companion, context, title, url, null, url, null, null, null)
        } catch (e: Throwable) {
            logger.error("Couldn't open the image viewer", e)
            Utils.showToast("Couldn't open the picture")
        }
    }

    private val viewer: Pair<Any, Method> by lazy {
        val companion = WidgetMedia::class.java.getDeclaredField("Companion").get(null)!!
        val launch = companion.javaClass.getDeclaredMethod(
            "launch",
            Context::class.java,
            String::class.java,
            String::class.java,
            String::class.java,
            String::class.java,
            Int::class.javaObjectType,
            Int::class.javaObjectType,
            MediaType::class.java,
        )
        launch.isAccessible = true
        companion to launch
    }

    private companion object {
        /** The largest size Discord's image server makes. */
        const val LARGEST = 4096
    }
}
