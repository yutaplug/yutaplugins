package com.github.yutaplug.fixes.newbadges

import android.content.Context
import com.aliucord.Utils
import com.aliucord.api.rn.user.RNUserProfile
import com.aliucord.entities.Plugin
import com.aliucord.PluginManager
import com.aliucord.patcher.PreHook
import com.discord.utilities.views.SimpleRecyclerAdapter
import com.discord.api.user.UserProfile
import com.discord.models.user.User
import com.discord.widgets.user.Badge
import com.github.yutaplug.fixes.Fix
import de.robv.android.xposed.XC_MethodHook
import java.util.Locale

/**
 * Aliucord's Badges core plugin replaces `getBadgesForUser` with the profile's `badges` (which Aliucord's own profile
 * request gets with the newer ones), plus Aliucord's developer, contributor and donor badges. Two things go wrong:
 *
 * - On current Aliucord it builds that list with the stdlib's `buildList`, whose `ListBuilder` needs
 *   `ArrayDeque.Companion`, which Discord's stripped `ArrayDeque` lacks: it throws `NoSuchFieldError` on every
 *   profile, and Discord's own three old badges show instead. Then this builds the list itself, the same way.
 * - A badge with an SVG `simple_icon_url` (Account Age, Quest and other newer ones) is blank, since Android can't
 *   decode SVG. Its `icon` hash also has a PNG on the CDN (`badge-icons/{icon}.png`), used instead.
 *
 * A badge's image URL goes in `Badge.objectType`, which the core plugin's other hook (on the badge view's `bind`,
 * unaffected) loads into the badge view.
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
        "Shows every badge on profiles, with the icons of newer Discord badges like Account Age, which are otherwise " +
            "blank or missing.",
    ) {
    override val alsoReplaces get() = listOf("NewDiscordBadges", "ModernNitroIcons")

    private var warned = false
    private var dedupeLogged = false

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
                    val user = param.args[0] as? User
                    // The core plugin's badges carry their image URL; Discord's own use an icon resource. With
                    // profile badges but none of the core plugin's, its list failed and Discord's was used.
                    val failed = profile.badges?.isNotEmpty() == true && list.none { it.icon == 0 && it.objectType != null }
                    if (failed) {
                        if (!warned) {
                            warned = true
                            logger.info("Aliucord's badge list failed; building it here")
                        }
                        param.result = build(profile, user)
                        return
                    }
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

        // Every list the profile header shows goes through its adapter's setData, also when another plugin builds
        // its own list or adds badges after Discord (or more than one plugin adds the profile's badges): each
        // badge is kept once there. Other adapters return at the first element's type check.
        patcher.patch(
            SimpleRecyclerAdapter::class.java.getDeclaredMethod("setData", List::class.java),
            PreHook { param ->
                val list = param.args[0] as? List<*> ?: return@PreHook
                if (list.size < 2 || list[0] !is Badge) return@PreHook
                val unique = withoutRepeats(list)
                if (unique.size != list.size) {
                    if (!dedupeLogged) {
                        dedupeLogged = true
                        logger.info("Removed ${list.size - unique.size} repeated badges from a profile")
                    }
                    param.args[0] = unique
                }
            },
        )
    }

    override fun stop(context: Context) {}

    /**
     * [list] without badges already in it: the same icon resource and tooltip, or (for image badges) the same image
     * or the same tooltip, so one badge added by two plugins with different image links is still caught.
     */
    private fun withoutRepeats(list: List<*>): List<Any?> {
        val tooltips = HashSet<String>()
        val images = HashSet<String>()
        val out = ArrayList<Any?>(list.size)
        for (item in list) {
            val badge = item as? Badge
            if (badge == null) {
                out.add(item)
                continue
            }
            val tooltip = (badge.tooltip ?: badge.text)?.toString()?.trim()?.lowercase(Locale.ROOT) ?: ""
            val image = if (badge.icon != 0) "res:${badge.icon}" else badge.objectType?.substringBefore('?') ?: ""
            val repeated = if (badge.icon != 0) {
                !images.add("$image|$tooltip")
            } else {
                val seenImage = image.isNotEmpty() && !images.add(image)
                val seenTooltip = tooltip.isNotEmpty() && !tooltips.add(tooltip)
                seenImage || seenTooltip
            }
            if (!repeated) out.add(badge)
        }
        return out
    }

    /** The profile's badges (as PNGs, in the core plugin's order), then the user's Aliucord badges. */
    private fun build(profile: RNUserProfile, user: User?): List<Badge> {
        val badges = ArrayList<Badge>()
        val fromProfile = profile.badges ?: emptyList()
        var i = fromProfile.size - 1
        while (i >= 0) {
            val data = fromProfile[i--]
            val hash = data.icon
            val url = if (hash != null && hash.isNotEmpty()) "$BADGE_ICONS$hash.png" else continue
            badges.add(Badge(0, null, data.description, false, url))
        }
        if (user != null) aliucordBadges(user.id, badges)
        return badges
    }

    /**
     * The developer, contributor, donor and custom badges Aliucord gives [userId], from the core plugin's own
     * downloaded list (its `aliucordBadges` field: `users` by id, each with `roles` and `custom`), read by reflection
     * since the plugin is internal. Nothing is added when it can't be read.
     */
    private fun aliucordBadges(userId: Long, into: MutableList<Badge>) {
        try {
            val core: Plugin = PluginManager.plugins["Badges"] ?: return
            val info = field(core, "aliucordBadges") ?: return
            val users = field(info, "users") as? Map<*, *> ?: return
            val data = users[userId] ?: return
            (field(data, "roles") as? List<*>)?.forEach { role ->
                when (role) {
                    "dev" -> into.add(Badge(Utils.getResId("ic_staff_badge_blurple_24dp", "drawable"), null, "Aliucord Developer", false, null))
                    "donor" -> into.add(Badge(0, null, "Aliucord Donor", false, DONOR_ICON))
                    "contributor" -> into.add(Badge(0, null, "Aliucord Contributor", false, CONTRIBUTOR_ICON))
                }
            }
            (field(data, "custom") as? List<*>)?.forEach { custom ->
                val url = field(custom ?: return@forEach, "url") as? String ?: return@forEach
                into.add(Badge(0, null, field(custom, "text") as? String, false, url))
            }
        } catch (e: Throwable) {
            logger.warn("Couldn't read Aliucord's badges: ${e.message}")
        }
    }

    private fun field(of: Any, name: String): Any? {
        var type: Class<*>? = of.javaClass
        while (type != null) {
            try {
                return type.getDeclaredField(name).apply { isAccessible = true }.get(of)
            } catch (_: NoSuchFieldException) {
                type = type.superclass
            }
        }
        return null
    }

    /** A badge the core plugin made (no icon resource) whose image is an SVG. */
    private fun hasSvgIcon(badge: Badge): Boolean {
        if (badge.icon != 0) return false
        val url = badge.objectType ?: return false
        return url.substringBefore('?').lowercase(Locale.ROOT).endsWith(".svg")
    }

    private companion object {
        const val BADGE_ICONS = "https://cdn.discordapp.com/badge-icons/"
        const val DONOR_ICON = "https://cdn.discordapp.com/emojis/859801776232202280.webp"
        const val CONTRIBUTOR_ICON = "https://cdn.discordapp.com/emojis/886587553187246120.webp"
    }
}
