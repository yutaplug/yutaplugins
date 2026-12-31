package com.github.yutaplug.fixes.profileimages

import android.content.Context
import android.view.View
import android.view.ViewGroup
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.widgets.guilds.profile.WidgetGuildProfileSheet
import com.discord.widgets.guilds.profile.WidgetGuildProfileSheetViewModel
import de.robv.android.xposed.XC_MethodHook
import com.discord.models.user.User
import com.discord.player.MediaType
import com.discord.utilities.icon.IconUtils
import com.discord.widgets.media.WidgetMedia
import com.discord.widgets.user.profile.UserProfileHeaderView
import com.discord.widgets.user.profile.UserProfileHeaderViewModel
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.fakenitro.ProfilePart
import com.github.yutaplug.fixes.fakenitro.ProfileSources
import com.github.yutaplug.fixes.fakenitro.UserBgFix
import com.github.yutaplug.fixes.fakenitro.UserPfpFix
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
        "Tap the avatar or banner in someone's profile, or the icon or banner in a server's profile, to see it in " +
            "full screen.",
    ) {
    private val avatarId by lazy { Utils.getResId("large_avatar", "id") }
    private val bannerId by lazy { Utils.getResId("banner", "id") }

    override fun start(context: Context) {
        patcher.patch(
            UserProfileHeaderView::class.java.getDeclaredMethod(
                "updateViewState",
                UserProfileHeaderViewModel.ViewState.Loaded::class.java,
            ),
            // Highest priority: its after-part runs last, after Aliucord's avatar decorations configured theirs.
            object : XC_MethodHook(PRIORITY_HIGHEST) {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val state = param.args[0] as UserProfileHeaderViewModel.ViewState.Loaded
                    if (state.editable) return
                    val header = param.thisObject as View
                    val title = state.user.username
                    header.findViewById<View>(avatarId)?.let { avatar ->
                        val url = avatarUrl(state)
                        // Aliucord draws avatar decorations as a bigger view on top of the picture, which took the
                        // tap: everything in the avatar opens it.
                        onTapInside(avatar, View.OnClickListener { open(it.context, title, url) })
                    }
                    // Without a banner image the color strip keeps Discord's listener.
                    val banner = bannerUrl(state) ?: return
                    header.findViewById<View>(bannerId)?.setOnClickListener { open(it.context, title, banner) }
                }
            },
        )

        // The server profile sheet (tap the server's name): its icon and banner open in full size too.
        patcher.patch(
            WidgetGuildProfileSheet::class.java.getDeclaredMethod("configureUI", WidgetGuildProfileSheetViewModel.ViewState.Loaded::class.java),
            Hook { call ->
                val root = (call.thisObject as WidgetGuildProfileSheet).view ?: return@Hook
                val state = call.args[0] as WidgetGuildProfileSheetViewModel.ViewState.Loaded
                val name = state.guildName ?: ""
                val icon = serverIconUrl(state.guildId, state.guildIcon)
                root.findViewById<View>(Utils.getResId("guild_profile_sheet_icon", "id"))?.let { view ->
                    if (icon != null) {
                        view.setOnClickListener { open(it.context, name, icon) }
                    } else {
                        view.setOnClickListener(null)
                        view.isClickable = false
                    }
                }
                val banner = serverBannerUrl(state.banner)
                root.findViewById<View>(Utils.getResId("guild_profile_sheet_banner", "id"))?.let { view ->
                    if (banner != null) {
                        view.setOnClickListener { open(it.context, name, banner) }
                    } else {
                        view.setOnClickListener(null)
                        view.isClickable = false
                    }
                }
            },
        )
    }

    /** [listener] on [view] and everything inside it. */
    private fun onTapInside(view: View, listener: View.OnClickListener) {
        view.setOnClickListener(listener)
        if (view !is ViewGroup) return
        var i = 0
        while (i < view.childCount) onTapInside(view.getChildAt(i++), listener)
    }

    /** A server's icon at full size (animated ones as GIFs), or null when it has none. */
    private fun serverIconUrl(guildId: Long, hash: String?): String? {
        if (hash == null || hash.isEmpty()) return null
        val ext = if (hash.startsWith("a_")) "gif" else "png"
        return "https://cdn.discordapp.com/icons/$guildId/$hash.$ext?size=$LARGEST"
    }

    /** The sheet's banner at full size: the server's banner, or its invite splash, which the sheet shows instead. */
    private fun serverBannerUrl(banner: WidgetGuildProfileSheetViewModel.Banner?): String? {
        val hash = banner?.hash ?: return null
        if (hash.isEmpty()) return null
        return when (banner.type) {
            WidgetGuildProfileSheetViewModel.Banner.Type.BANNER -> {
                val ext = if (hash.startsWith("a_")) "gif" else "png"
                "https://cdn.discordapp.com/banners/${banner.guildId}/$hash.$ext?size=$LARGEST"
            }
            WidgetGuildProfileSheetViewModel.Banner.Type.SPLASH ->
                "https://cdn.discordapp.com/splashes/${banner.guildId}/$hash.png?size=$LARGEST"
            else -> null
        }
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
        if (!ProfileSources.isSwitched(ProfilePart.AVATAR, user.id)) UserPfpFix.pictureOf(user.id)?.let { return it }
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
        if (hash != null && hash.startsWith("data:")) return null
        val own = if (hash == null || hash.isEmpty()) null else IconUtils.INSTANCE.getForUserBanner(user.id, hash, LARGEST, true)
        return ProfileSources.pick(ProfilePart.BANNER, user.id, own, UserBgFix.bannerOf(user.id))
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
