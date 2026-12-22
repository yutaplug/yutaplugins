package com.github.yutaplug.fixes.serverlinks

import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.fragments.SettingsPage
import com.discord.stores.StoreStream
import com.discord.utilities.drawable.DrawableCompat
import com.discord.utilities.images.MGImages
import com.discord.utilities.platform.Platform
import com.discord.utilities.uri.UriHandler
import com.discord.widgets.settings.connections.WidgetSettingsUserConnections
import com.github.yutaplug.fixes.CaptchaRequests
import com.github.yutaplug.fixes.OpenActivities
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.github.yutaplug.fixes.markdown.GameSheet
import com.github.yutaplug.fixes.onboarding.PickRow
import com.github.yutaplug.fixes.updater.UpdaterUi
import org.json.JSONArray
import org.json.JSONObject

private val logger = Logger("Fixes/LinkedRoles")

private fun yourRoles(guildId: Long): List<Long> =
    StoreStream.getGuilds().getMember(guildId, StoreStream.getUsers().me.id)?.roles ?: emptyList()

private fun roleOf(guildId: Long, roleId: Long) = StoreStream.getGuilds().roles[guildId]?.get(roleId)

/** The roles of a server you get by connecting accounts. Tapping one opens its [LinkedRolePage]. */
internal class LinkedRolesPage(private val guildId: Long) : SettingsPage() {
    private var open = false

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        open = true
        ServerPages.prepare(linearLayout)
        setActionBarTitle("Linked Roles")
        StoreStream.getGuilds().getGuild(guildId)?.name?.let { setActionBarSubtitle(it) }
        val status = ServerPages.note(linearLayout.context, "Loading the roles…")
        addView(status)
        ServerPages.load(
            {
                val list = ServerPages.get("/guilds/$guildId/roles/connections-configurations")
                ServerPages.objects(if (list == null) null else JSONArray(list)).map { ServerPages.id(it, "role_id") }
            },
            { roles ->
                if (open) {
                    status.text = if (roles.isEmpty()) {
                        "This server doesn't have linked roles."
                    } else {
                        "Connect your accounts to get these roles."
                    }
                    show(roles)
                }
            },
            { e ->
                logger.error("Couldn't load the linked roles of server $guildId", e)
                if (open) status.text = "Couldn't load the roles: ${e.message}"
            },
        )
    }

    override fun onDestroyView() {
        open = false
        super.onDestroyView()
    }

    private fun show(roleIds: List<Long>) {
        val context = linearLayout.context
        val yours = yourRoles(guildId)
        val card = PickRow.card(context)
        var last: PickRow? = null
        for (roleId in roleIds) {
            val role = roleOf(guildId, roleId) ?: continue
            val has = roleId in yours
            val row = PickRow(context, role.g(), if (has) "You have this role" else "Tap to see what it needs")
            // Without a color of its own, the role shows in the row's.
            val tint = if (role.b() == 0) ThemeUi.color(context, "colorInteractiveNormal", Color.LTGRAY) else role.b() or (0xFF shl 24)
            if (role.b() != 0) row.title.setTextColor(tint)
            row.icon.setImageDrawable(PickRow.ownIcon(GameSheet.fixResources, "ic_linked_roles", tint))
            row.check.isChecked = has
            row.view.setOnClickListener { Utils.openPageWithProxy(it.context, LinkedRolePage(guildId, roleId)) }
            last?.lineShown = true
            last = row
            card.addView(row.view)
        }
        if (last != null) addView(card)
    }
}

/**
 * What one linked role needs, which of it you have, and a button to get the role or give it back. The role needs every
 * requirement of any one group (docs.discord.food: Role Connection Configuration Object).
 */
internal class LinkedRolePage(private val guildId: Long, private val roleId: Long) : SettingsPage() {
    private var open = false
    private var busy = false

    private class Needs(val groups: List<List<JSONObject>>, val apps: JSONObject?)

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        open = true
        ServerPages.prepare(linearLayout)
        setActionBarTitle(roleOf(guildId, roleId)?.g() ?: "Linked role")
        StoreStream.getGuilds().getGuild(guildId)?.name?.let { setActionBarSubtitle(it) }
        refresh()
    }

    override fun onDestroyView() {
        open = false
        super.onDestroyView()
    }

    private fun refresh() {
        linearLayout.removeAllViews()
        val status = ServerPages.note(linearLayout.context, "Checking what this role needs…")
        addView(status)
        ServerPages.load(
            { load() },
            { needs ->
                if (open) {
                    linearLayout.removeAllViews()
                    show(needs, roleId in yourRoles(guildId))
                }
            },
            { e ->
                logger.error("Couldn't check linked role $roleId of server $guildId", e)
                if (open) status.text = "Couldn't check what this role needs: ${e.message}"
            },
        )
    }

    private fun load(): Needs {
        val text = ServerPages.get("/guilds/$guildId/roles/$roleId/connections/eligibility")
        val all = if (text == null) JSONArray() else JSONArray(text)
        val groups = ArrayList<List<JSONObject>>()
        var i = 0
        while (i < all.length()) ServerPages.objects(all.optJSONArray(i++)).takeIf { it.isNotEmpty() }?.let { groups.add(it) }
        // The server's list has the apps too, in case one comes here without its verification link.
        val missing = groups.any { group -> group.any { it.optString("connection_type") == APPLICATION && verifyLink(it.optJSONObject("application")).isEmpty() } }
        val apps = if (!missing) {
            null
        } else {
            try {
                val list = ServerPages.get("/guilds/$guildId/roles/connections-configurations")
                ServerPages.objects(if (list == null) null else JSONArray(list))
                    .firstOrNull { ServerPages.id(it, "role_id") == roleId }?.optJSONObject("applications")
            } catch (e: Exception) {
                logger.warn("Couldn't load the role's apps: ${e.message}")
                null
            }
        }
        return Needs(groups, apps)
    }

    private fun show(needs: Needs, has: Boolean) {
        val context = linearLayout.context
        if (needs.groups.isEmpty()) {
            addView(ServerPages.note(context, "This role isn't a linked role anymore."))
            return
        }
        val several = needs.groups.size > 1
        addView(
            ServerPages.note(
                context,
                when {
                    has -> "You have this role."
                    several -> "Meet everything in any one of these to get this role."
                    else -> "Meet all of these to get this role. Tap one you're missing to connect the account."
                },
            ),
        )
        for ((index, group) in needs.groups.withIndex()) {
            if (several) addView(ServerPages.header(context, "Option ${index + 1}"))
            val card = PickRow.card(context)
            for (need in group) {
                val row = needRow(need, needs.apps)
                row.lineShown = need !== group.last()
                card.addView(row.view)
            }
            addView(card)
        }
        val eligible = needs.groups.any { group -> group.all { it.optBoolean("result") } }
        val buttons = ArrayList<View>()
        if (has) {
            buttons.add(UpdaterUi.button(context, "Remove role", UpdaterUi.Kind.RED) { change(false) })
        } else {
            buttons.add(UpdaterUi.button(context, "Get role", UpdaterUi.Kind.PRIMARY) { change(true) }.apply { isEnabled = eligible })
            buttons.add(UpdaterUi.button(context, "Check again", UpdaterUi.Kind.SECONDARY) { refresh() })
        }
        val side = ThemeUi.dp(context, 12)
        linearLayout.addView(
            UpdaterUi.buttonRow(context, buttons),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { setMargins(side, 0, side, side) },
        )
    }

    private fun needRow(need: JSONObject, apps: JSONObject?): PickRow {
        val context = linearLayout.context
        val type = need.optString("connection_type")
        val isApp = type == APPLICATION
        val met = need.optBoolean("result")
        val appId = ServerPages.id(need, "application_id")
        val app = need.optJSONObject("application") ?: apps?.optJSONObject(appId.toString())
        val name = if (isApp) ServerPages.text(app, "name").ifEmpty { "An app" } else platformName(type)
        val row = PickRow(context, name, if (isApp) appNeed(need) else accountNeed(type, need))
        row.title.maxLines = 2
        row.check.isChecked = met
        row.check.contentDescription = if (met) "You have this" else "You're missing this"
        val hash = ServerPages.text(app, "icon")
        val platformIcon = if (isApp) null else platformOf(type)?.themedPlatformImage
        when {
            isApp && hash.isNotEmpty() -> MGImages.setImage(row.icon, "https://cdn.discordapp.com/app-icons/$appId/$hash.png?size=64")
            platformIcon != null -> row.icon.setImageDrawable(
                ContextCompat.getDrawable(context, DrawableCompat.getThemedDrawableRes(context, platformIcon, 0)),
            )
            else -> row.icon.setImageDrawable(
                PickRow.ownIcon(GameSheet.fixResources, "ic_linked_roles", ThemeUi.color(context, "colorInteractiveNormal", Color.LTGRAY)),
            )
        }
        if (!met) {
            row.view.setOnClickListener {
                when {
                    isApp -> {
                        val link = verifyLink(app).ifEmpty { verifyLink(apps?.optJSONObject(appId.toString())) }
                        if (link.isEmpty()) {
                            Utils.showToast("$name didn't say where to connect your account", true)
                        } else {
                            UriHandler.INSTANCE.handle(it.context, link, false, false, null)
                        }
                    }
                    // Discord's own Connections page, which adds the types this version knows.
                    platformOf(type)?.enabled == true -> WidgetSettingsUserConnections.launch(it.context)
                    else -> Utils.showToast("This version of Discord can't connect $name, do it in newer Discord or a browser", true)
                }
            }
        }
        return row
    }

    private fun change(get: Boolean) {
        if (busy) return
        busy = true
        // Discord's client posts to both; the docs have PUT for the first.
        val path = "/guilds/$guildId/roles/$roleId/connections/" + if (get) "assign" else "unassign"
        CaptchaRequests.send({ OpenActivities.front() }, logger, path, "POST", JSONObject()) { _, error ->
            busy = false
            if (error != null) {
                Utils.showToast(if (get) "Couldn't get the role: $error" else "Couldn't remove the role: $error", true)
                return@send
            }
            Utils.showToast(if (get) "You got the role" else "Role removed")
            // The new roles come a moment later through the gateway, so the page goes by the answer.
            if (open) ChannelListParts.activityOf(linearLayout.context)?.finish()
        }
    }

    private companion object {
        const val APPLICATION = "application"

        fun platformOf(type: String): Platform? = Platform.values().firstOrNull { it != Platform.NONE && it.name.equals(type, true) }

        fun verifyLink(app: JSONObject?): String =
            ServerPages.text(app, "role_connections_verification_url").ifEmpty { ServerPages.text(app, "connection_entrypoint_url") }

        fun platformName(type: String): String = platformOf(type)?.properName ?: when (type) {
            "paypal" -> "PayPal"
            "ebay" -> "eBay"
            "tiktok" -> "TikTok"
            "epicgames" -> "Epic Games"
            "riotgames" -> "Riot Games"
            "battlenet" -> "Battle.net"
            "bungie" -> "Bungie.net"
            "amazon-music" -> "Amazon Music"
            "domain" -> "Domain"
            else -> type.substring(0, 1).uppercase() + type.substring(1)
        }

        /** An app's requirement: its operators compare whole numbers (1 to 4), days before today (5, 6) and yes or no (7, 8). */
        fun appNeed(need: JSONObject): String {
            val name = ServerPages.text(need, "name")
            if (name.isEmpty()) return "Connect your account"
            val value = ServerPages.text(need, "value")
            val about = ServerPages.text(need, "description")
            val rule = when (need.optInt("operator")) {
                1 -> "$name: $value or less"
                2 -> "$name: $value or more"
                3 -> "$name: exactly $value"
                4 -> "$name: anything but $value"
                5 -> "$name: at least $value days ago"
                6 -> "$name: in the last $value days"
                8 -> "Not: $name"
                else -> name
            }
            return if (about.isEmpty() || about == name) rule else "$rule\n$about"
        }

        /** A connected account's requirement: its operators are equal, not equal, less than and more than (1 to 4). */
        fun accountNeed(type: String, need: JSONObject): String {
            val field = ServerPages.text(need, "connection_metadata_field")
            if (field.isEmpty()) return "Connect your account"
            val value = ServerPages.text(need, "value").toDoubleOrNull()?.let { Math.round(it) } ?: 0L
            val yesOrNo = when (field) {
                "verified" -> if (type == "paypal") "Verified account" else "Verified"
                "gold" -> "Reddit Gold"
                "mod" -> "Moderator"
                "top_rated_seller" -> "Top rated seller"
                else -> null
            }
            val operator = need.optInt("operator")
            if (yesOrNo != null) return if ((operator == 1) == (value != 0L)) yesOrNo else "Not: $yesOrNo"
            val amount = when (operator) {
                3 -> "${Math.max(0L, value - 1)} or less"
                4 -> "${value + 1} or more"
                2 -> "anything but $value"
                else -> "exactly $value"
            }
            if (field == "created_at") return "Account age in days: $amount"
            val what = when (field) {
                "total_karma" -> "Karma"
                "game_count" -> "Games"
                "item_count_tf2" -> "Team Fortress 2 items"
                "item_count_dota2" -> "Dota 2 items"
                "followers_count", "follower_count" -> "Followers"
                "following_count" -> "Following"
                "statuses_count" -> "Posts"
                "likes_count" -> "Likes"
                "watches" -> "Watches"
                "films_in_diary_this_year" -> "Films in the diary this year"
                "positive_feedback_percentage" -> "Positive feedback in percent"
                "unique_positive_feedback_count" -> "Positive feedback"
                "unique_negative_feedback_count" -> "Negative feedback"
                else -> field.replace('_', ' ')
            }
            return "$what: $amount"
        }
    }
}
