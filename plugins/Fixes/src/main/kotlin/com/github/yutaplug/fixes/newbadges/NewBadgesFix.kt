package com.github.yutaplug.fixes.newbadges

import android.content.Context
import com.aliucord.api.rn.user.RNUserProfile
import com.discord.api.user.UserProfile
import com.discord.models.user.User
import com.discord.widgets.user.Badge
import com.github.yutaplug.fixes.Fix
import de.robv.android.xposed.XC_MethodHook
import java.util.Locale

/**
 * Aliucord's Badges core plugin shows the profile's `badges`, which Aliucord's own profile request already gets with
 * the newer ones (it sends newer client properties for that). But for a badge with an SVG `simple_icon_url` (Account
 * Age, Quest and other newer ones) the core plugin loads the SVG, which Android can't decode, so the badge is blank.
 * Its `icon` hash also has a PNG on the CDN (`badge-icons/{icon}.png`), so the badge list swaps the SVG for that.
 * The URL is carried in `Badge.objectType`, which the core plugin loads into the badge view.
 *
 * Only the badge list is touched: no request is changed or added. An earlier version replaced the profile request
 * and identified as the web client, which logged accounts out (Discord takes one token showing up as two different
 * clients as stolen). Never send requests here as anything but Aliucord's own client.
 *
 * Aliucord *replaces* `getBadgesForUser` and is hooked first, so a normal-priority hook registered after it never
 * runs at all: the hook needs the highest priority.
 */
internal class NewBadgesFix :
    Fix(
        "NewBadges",
        "New badges",
        "Shows the icons of newer Discord badges on profiles, like Account Age, which are otherwise blank.",
    ) {
    override fun start(context: Context) {
        patcher.patch(
            Badge.Companion::class.java,
            "getBadgesForUser",
            arrayOf(
                User::class.java,
                UserProfile::class.java,
                Boolean::class.javaPrimitiveType!!,
                Boolean::class.javaPrimitiveType!!,
                Context::class.java,
            ),
            object : XC_MethodHook(PRIORITY_HIGHEST) {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val profile = param.args[1] as? RNUserProfile ?: return
                    @Suppress("UNCHECKED_CAST")
                    val list = param.result as? List<Badge> ?: return
                    if (list.none(::hasSvgIcon)) return
                    val profileBadges = profile.badges ?: return
                    param.result = list.map { badge ->
                        if (!hasSvgIcon(badge)) return@map badge
                        // The core plugin sets the tooltip to the profile badge's description, so that finds it.
                        val tooltip = badge.tooltip?.toString()
                        val hash = profileBadges.firstOrNull { it.description == tooltip }?.icon
                        if (hash == null || hash.isEmpty()) return@map badge
                        Badge(0, badge.text, badge.tooltip, badge.showPremiumUpSell, "$BADGE_ICONS$hash.png")
                    }
                }
            },
        )
    }

    override fun stop(context: Context) {}

    /** A badge the core plugin made (no icon resource) whose image is an SVG. */
    private fun hasSvgIcon(badge: Badge): Boolean {
        if (badge.icon != 0) return false
        val url = badge.objectType ?: return false
        return url.substringBefore('?').lowercase(Locale.ROOT).endsWith(".svg")
    }

    private companion object {
        const val BADGE_ICONS = "https://cdn.discordapp.com/badge-icons/"
    }
}
