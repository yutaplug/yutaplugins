package com.github.yutaplug.fixes.connectioninfo

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.fragment.app.FragmentActivity
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.api.connectedaccounts.ConnectedAccount
import com.discord.stores.StoreStream
import com.discord.utilities.platform.Platform
import com.discord.widgets.user.profile.UserProfileConnectionsView
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.ProfileResponses
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.onboarding.PickRow
import com.discord.api.user.UserProfile
import de.robv.android.xposed.XC_MethodHook
import org.json.JSONObject
import java.text.DateFormat
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Locale
import java.util.TimeZone
import java.util.WeakHashMap
import b.a.a.i as ConnectionMenu

/**
 * Profile connections as newer Discord shows them:
 * - under a connection that shares them, its details (from its `metadata`, which 126.21 drops when it reads the
 *   profile): when the account was made, numbers like Steam games, Reddit karma or followers, and tags like Mod;
 * - a check after the name of a verified one, an arrow on those with a link, and lines between them;
 * - an icon for each connection type newer than 126.21 (Bluesky, TikTok, Roblox, ...), and tapping one opens
 *   Discord's own connection menu (Copy username, and Open in browser with newer Discord's link to the profile);
 * - Riot Games and Battle.net accounts, which aren't in the profile anymore ([LinkedGameRows]).
 */
internal class ProfileConnections :
    Fix(
        "ConnectionInfo",
        "Profile connections",
        "Shows connection details (verified, member since, Steam games and items, Reddit karma, followers) and icons " +
            "for newer connection types on profiles, like newer Discord.",
    ) {
    /** What each connection shares, by the connection Discord read. */
    private val details: MutableMap<ConnectedAccount, ConnectionDetails> = Collections.synchronizedMap(WeakHashMap())

    /** Each profile response: its connections' details (which 126.21 drops) are taken from its text. */
    private val onProfile = ProfileResponses.Listener { profile, text -> rememberDetails(profile, text) }

    private val linkedGames by lazy { LinkedGameRows(logger) }

    override fun start(context: Context) {
        ProfileResponses.listen(patcher.api, onProfile)
        linkedGames.start(patcher)
        // At the highest priority: it still runs when another plugin replaces how the row is filled.
        patcher.patch(
            UserProfileConnectionsView.ViewHolder::class.java.getDeclaredMethod(
                "onConfigure",
                Integer.TYPE,
                UserProfileConnectionsView.ConnectedAccountItem::class.java,
            ),
            object : XC_MethodHook(PRIORITY_HIGHEST) {
                override fun afterHookedMethod(param: MethodHookParam) {
                    if (param.hasThrowable()) return
                    val holder = param.thisObject as UserProfileConnectionsView.ViewHolder
                    val row = holder.itemView as? TextView ?: return
                    try {
                        fill(row, (param.args[1] as UserProfileConnectionsView.ConnectedAccountItem).connectedAccount)
                    } catch (e: Throwable) {
                        logger.error("Could not show a connection", e)
                    }
                }
            },
        )
        // Not while a row is filled: that's during the list's layout, when it refuses new decorations.
        patcher.patch(
            UserProfileConnectionsView::class.java.declaredMethods.first { it.name == "updateViewState" },
            Hook { call ->
                (call.thisObject as View)
                    .findViewById<RecyclerView>(Utils.getResId("user_profile_connections_view_recycler", "id"))
                    ?.let { addLines(it) }
            },
        )
        // Discord's connection menu, when this fix opened it for a newer type: that type's icon in its header.
        patcher.patch(
            ConnectionMenu::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook { call ->
                val type = (call.thisObject as ConnectionMenu).arguments?.getString(TYPE_ARG) ?: return@Hook
                val header = (call.args[0] as View)
                    .findViewById<TextView>(Utils.getResId("connected_account_actions_dialog_header", "id")) ?: return@Hook
                icon(type)?.let { header.setCompoundDrawablesRelativeWithIntrinsicBounds(it, null, null, null) }
            },
        )
    }

    override fun stop(context: Context) {
        ProfileResponses.forget(onProfile)
        linkedGames.stop()
        details.clear()
    }

    /** Matches each connection Discord read from [text] with its JSON, and keeps its detail lines. */
    private fun rememberDetails(profile: Any?, text: String) {
        val accounts = (profile as? UserProfile)?.b() ?: return
        try {
            val list = JSONObject(text).optJSONArray("connected_accounts") ?: return
            val byKey = HashMap<String, JSONObject>()
            var i = 0
            while (i < list.length()) {
                val json = list.optJSONObject(i++) ?: continue
                byKey[json.optString("type") + ":" + json.optString("id")] = json
            }
            for (account in accounts) {
                val json = byKey[account.g() + ":" + account.b()] ?: continue
                val shared = detailsOf(json) ?: continue
                if (!shared.isEmpty) details[account] = shared
            }
        } catch (e: Exception) {
            logger.error("Could not read connection details", e)
        }
    }

    private fun addLines(list: RecyclerView) {
        var i = 0
        while (i < list.itemDecorationCount) if (list.getItemDecorationAt(i++) is ConnectionLines) return
        list.addItemDecoration(ConnectionLines(list.context))
    }

    private fun fill(row: TextView, account: ConnectedAccount) {
        val type = account.g()
        val platform = Platform.from(account)
        val known = platform != Platform.NONE
        if (!known) row.setOnClickListener { openMenu(it, account) }
        val link = if (known) platform.getProfileUrl(account) else profileLink(account)
        val arrow = if (link.isNullOrEmpty()) {
            null
        } else {
            val faint = ThemeUi.color(row.context, "colorInteractiveNormal", Color.GRAY)
            PickRow.ownIcon(resources, "new_icon_linkexternalsmall", faint)
        }
        val icon = (if (known) null else icon(type)) ?: row.compoundDrawablesRelative[0]
        row.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, arrow, null)
        val text = ConnectionText(row.context, resources).write(account.d(), account.h(), details[account])
        row.text = text
        row.contentDescription = "$type, $text"
    }

    private fun openMenu(from: View, account: ConnectedAccount) {
        var context: Context = from.context
        while (context !is FragmentActivity && context is ContextWrapper) context = context.baseContext
        val activity = context as? FragmentActivity ?: Utils.appActivity
        val menu = ConnectionMenu()
        menu.arguments = Bundle().apply {
            putString("ARG_USERNAME", account.d())
            putString("ARG_PROFILE_URL", profileLink(account) ?: "")
            putInt("ARG_THEMED_PLATFORM_IMAGE_RES", 0)
            putString(TYPE_ARG, account.g())
        }
        menu.show(activity.supportFragmentManager, "ConnectionActions")
    }

    /** Newer Discord's link to the account's profile, for the types 126.21 doesn't know. */
    private fun profileLink(account: ConnectedAccount): String? {
        val id = account.b()
        val user = Uri.encode(account.d())
        val type = account.g()
        return when (type) {
            "bluesky" -> "https://bsky.app/profile/" + Uri.encode(id, ":")
            "roblox" -> "https://roblox.com/users/" + Uri.encode(id) + "/profile"
            "ebay" -> "https://www.ebay.com/usr/$user"
            "tiktok" -> "https://www.tiktok.com/@$user"
            "instagram" -> "https://www.instagram.com/$user"
            "letterboxd" -> "https://letterboxd.com/$user/"
            "mastodon" -> if (id.startsWith("https://")) id else null
            "domain" -> "https://$id/"
            else -> null
        }
    }

    /** This plugin's icon for a connection type, the light one on the light theme if there is one. */
    private fun icon(type: String): Drawable? {
        val own = resources ?: return null
        val base = "connection_" + type.replace("-", "")
        val lightTheme = StoreStream.getUserSettingsSystem().theme == "light"
        val candidates = if (lightTheme) listOf(base + "_light", base) else listOf(base)
        val found = candidates.map { own.getIdentifier(it, "drawable", OWN_PACKAGE) }.firstOrNull { it != 0 } ?: return null
        return ResourcesCompat.getDrawable(own, found, null)
    }

    // region details

    /**
     * What a connection that shares its details says about its account. Discord's web client has the names of the
     * details of Steam, Reddit, Bluesky, Twitter, TikTok, eBay and Letterboxd.
     */
    private fun detailsOf(json: JSONObject): ConnectionDetails? {
        if (json.optBoolean("revoked") || json.optInt("metadata_visibility", 1) != 1) return null
        val metadata = json.optJSONObject("metadata") ?: return null
        val numbers = ArrayList<ConnectionNumber>()
        val tags = ArrayList<String>()
        fun number(label: String, vararg keys: String, allowNegative: Boolean = false, icon: String? = null, unit: String = "") {
            val value = keys.asSequence().mapNotNull { metadata.optString(it).toLongOrNull() }.firstOrNull() ?: return
            if (value < 0 && !allowNegative) return
            numbers.add(ConnectionNumber(NumberFormat.getIntegerInstance().format(value) + unit, label, icon))
        }
        fun tag(name: String, key: String) {
            val value = metadata.optString(key)
            if (value == "1" || value == "true") tags.add(name)
        }
        when (json.optString("type")) {
            "steam" -> {
                number("Games", "game_count")
                number("items", "item_count_dota2", icon = "new_icon_dota2")
                number("items", "item_count_tf2", icon = "new_icon_tf2")
            }
            "reddit" -> {
                number("Karma", "total_karma", allowNegative = true)
                tag("Gold", "gold")
                tag("Mod", "mod")
            }
            "ebay" -> {
                number("Positive feedback", "positive_feedback_percentage", unit = "%")
                tag("Top Rated Seller", "top_rated_seller")
            }
            "letterboxd" -> {
                number("Films watched", "watches")
                number("Films logged this year", "films_in_diary_this_year")
            }
            "bluesky", "twitter" -> {
                number("Posts", "statuses_count", "tweet_count")
                number("Followers", "followers_count", "follower_count")
            }
            "tiktok" -> {
                number("Followers", "follower_count")
                number("Following", "following_count")
                number("Likes", "likes_count")
            }
            "youtube" -> {
                number("Subscribers", "subscriber_count")
                number("Videos", "video_count")
            }
            "github" -> {
                number("Repositories", "public_repos")
                number("Followers", "followers")
            }
            "twitch" -> number("Followers", "followers_count")
        }
        return ConnectionDetails(madeOn(metadata.optString("created_at")), numbers, tags)
    }

    /** The day an account was made. In UTC both ways: the time of day could move it to another date. */
    private fun madeOn(value: String): String? {
        if (value.length < 10) return null
        val utc = TimeZone.getTimeZone("UTC")
        val reader = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT)
        reader.isLenient = false
        reader.timeZone = utc
        val date = try {
            reader.parse(value.substring(0, 10))
        } catch (_: Exception) {
            null
        } ?: return null
        val writer = DateFormat.getDateInstance(DateFormat.MEDIUM)
        writer.timeZone = utc
        return writer.format(date)
    }

    // endregion

    private companion object {
        const val OWN_PACKAGE = "com.github.yutaplug.fixes"
        const val TYPE_ARG = "fixes_connection_type"
    }
}
