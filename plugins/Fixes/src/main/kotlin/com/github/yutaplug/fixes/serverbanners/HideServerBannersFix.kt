package com.github.yutaplug.fixes.serverbanners

import android.content.Context
import com.aliucord.patcher.PreHook
import com.discord.models.member.GuildMember
import com.discord.widgets.user.profile.UserProfileHeaderView
import com.discord.widgets.user.profile.UserProfileHeaderViewModel
import com.github.yutaplug.fixes.Fix
import java.lang.reflect.Field
import java.lang.reflect.Modifier

/**
 * Profiles show the person's own banner instead of the one they set for the server. The header picks the server's
 * banner when the shown member has one (`configureBanner`, private, so it's done in the public `updateViewState`
 * that calls it): the state it gets is given a copy of the member without a banner. The member in Discord's store
 * is never changed. Your own profile editor (an editable header) keeps showing the banner you're editing.
 */
internal class HideServerBannersFix :
    Fix(
        "HideServerBanners",
        "Hide server banners",
        "Profiles show the person's own banner instead of the banner they set for that server.",
    ) {
    override fun start(context: Context) {
        patcher.patch(
            UserProfileHeaderView::class.java.getDeclaredMethod(
                "updateViewState",
                UserProfileHeaderViewModel.ViewState.Loaded::class.java,
            ),
            PreHook { call ->
                val state = call.args[0] as? UserProfileHeaderViewModel.ViewState.Loaded ?: return@PreHook
                if (state.editable) return@PreHook
                val member = state.guildMember ?: return@PreHook
                if (member.bannerHash == null) return@PreHook
                try {
                    STATE_MEMBER.set(state, withoutBanner(member))
                } catch (e: Throwable) {
                    logger.error("Couldn't hide the server banner", e)
                }
            },
        )
    }

    /**
     * A copy of [member] with no banner. Every other field is copied as it is, Aliucord's own included (it adds
     * decorations to members), so nothing else of the profile changes.
     */
    private fun withoutBanner(member: GuildMember): GuildMember {
        val copy = member.copy(
            member.color,
            member.hoistRoleId,
            member.roles,
            member.nick,
            member.premiumSince,
            member.pending,
            member.joinedAt,
            member.guildId,
            member.userId,
            member.avatarHash,
            null,
            member.bio,
            member.communicationDisabledUntil,
        )
        for (field in MEMBER_FIELDS) field.set(copy, field.get(member))
        return copy
    }

    override fun stop(context: Context) {}

    private companion object {
        val STATE_MEMBER: Field by lazy {
            UserProfileHeaderViewModel.ViewState.Loaded::class.java.getDeclaredField("guildMember")
                .apply { isAccessible = true }
        }

        /** The member's instance fields other than its banner. */
        val MEMBER_FIELDS: List<Field> by lazy {
            GuildMember::class.java.declaredFields.filter {
                !Modifier.isStatic(it.modifiers) && it.name != "bannerHash"
            }.onEach { it.isAccessible = true }
        }
    }
}
