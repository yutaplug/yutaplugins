package com.github.yutaplug.fixes.connectioninfo

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.View
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.fragment.app.FragmentActivity
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.api.connectedaccounts.ConnectedAccount
import com.discord.stores.StoreStream
import com.discord.utilities.platform.Platform
import com.discord.widgets.user.profile.UserProfileConnectionsView
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.ThemeUi
import com.discord.api.user.UserProfile
import com.google.gson.TypeAdapter
import com.google.gson.internal.bind.ReflectiveTypeAdapterFactory
import com.google.gson.stream.JsonReader
import de.robv.android.xposed.XC_MethodHook
import okhttp3.ResponseBody
import org.json.JSONObject
import java.io.StringReader
import java.lang.reflect.Field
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
 *   profile): when the account was made, and numbers like Steam games, Reddit karma or followers;
 * - an icon for each connection type newer than 126.21 (Bluesky, TikTok, Roblox, ...), and tapping one opens
 *   Discord's own connection menu (Copy username, and Open in browser with newer Discord's link to the profile).
 */
internal class ProfileConnections :
    Fix(
        "ConnectionInfo",
        "Profile connections",
        "Shows connection details (member since, Steam games, Reddit karma, followers) and icons for newer " +
            "connection types on profiles, like newer Discord.",
    ) {
    /** Each connection's detail lines, by the connection Discord read. */
    private val details: MutableMap<ConnectedAccount, List<String>> = Collections.synchronizedMap(WeakHashMap())

    /** Which of Retrofit's response readers read user profiles (true) or something else (false). */
    private val profileReaders: MutableMap<Any, Boolean> = Collections.synchronizedMap(WeakHashMap())

    override fun start(context: Context) {
        // A profile response is read here; its connections' details (which 126.21 drops) are taken from its text.
        // This used to be a hook on Gson's object reader, which runs for every JSON object the app reads, on every
        // thread; on Android 7 that kept crashing the app in the garbage collector (heap corruption) at startup.
        // Retrofit's response reader only runs once per API response.
        val converter = Class.forName("i0.e0.a.c")
        val convert = converter.declaredMethods.firstOrNull {
            it.name == "convert" && it.parameterTypes.size == 1 && it.parameterTypes[0] == ResponseBody::class.java
        } ?: converter.getDeclaredMethod("convert", Any::class.java)
        val adapterField = converter.declaredFields.firstOrNull { TypeAdapter::class.java.isAssignableFrom(it.type) }
            ?.apply { isAccessible = true }
        patcher.patch(
            convert,
            PreHook { call ->
                val adapter = adapterField?.get(call.thisObject) as? TypeAdapter<*> ?: return@PreHook
                if (!readsProfiles(adapter)) return@PreHook
                val body = call.args[0] as? ResponseBody ?: return@PreHook
                try {
                    val text = body.d() // the whole response; this also closes it
                    val profile = adapter.read(JsonReader(StringReader(text)))
                    rememberDetails(profile, text)
                    call.result = profile
                } catch (e: Throwable) {
                    // The body is used up: fail like Discord's own reader would, so the request reports an error.
                    call.throwable = e
                }
            },
        )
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
                    val row = (param.thisObject as UserProfileConnectionsView.ViewHolder).itemView as? TextView ?: return
                    try {
                        fill(row, (param.args[1] as UserProfileConnectionsView.ConnectedAccountItem).connectedAccount)
                    } catch (e: Throwable) {
                        logger.error("Could not show a connection", e)
                    }
                }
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
        details.clear()
        profileReaders.clear()
    }

    /** By the JSON names Gson's reader for it reads: a profile has all of these. */
    private fun readsProfiles(adapter: Any): Boolean {
        profileReaders[adapter]?.let { return it }
        val names = if (adapter is ReflectiveTypeAdapterFactory.Adapter<*>) {
            try {
                (boundFields?.get(adapter) as? Map<*, *>)?.keys
            } catch (_: Throwable) {
                null
            }
        } else {
            null
        }
        val profile = names != null && names.containsAll(PROFILE_NAMES)
        profileReaders[adapter] = profile
        return profile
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
                val lines = detailLines(json)
                if (lines.isNotEmpty()) details[account] = lines
            }
        } catch (e: Exception) {
            logger.error("Could not read connection details", e)
        }
    }

    private fun fill(row: TextView, account: ConnectedAccount) {
        val type = account.g()
        if (Platform.from(account) == Platform.NONE) {
            icon(type)?.let { row.setCompoundDrawablesRelativeWithIntrinsicBounds(it, null, null, null) }
            row.setOnClickListener { openMenu(it, account) }
        }
        val lines = details[account] ?: return
        val text = SpannableStringBuilder(account.d())
        val from = text.length
        for (line in lines) text.append('\n').append(line)
        // Smaller and in the secondary color, like the descriptions in Discord's lists.
        text.setSpan(RelativeSizeSpan(0.85f), from, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        val secondary = ThemeUi.color(row.context, "colorHeaderSecondary", Color.GRAY)
        text.setSpan(ForegroundColorSpan(secondary), from, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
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

    /** "Member since …" and a line of numbers, for a connection that shares its details. */
    private fun detailLines(json: JSONObject): List<String> {
        if (json.optBoolean("revoked") || json.optInt("metadata_visibility", 1) != 1) return emptyList()
        val metadata = json.optJSONObject("metadata") ?: return emptyList()
        val lines = ArrayList<String>()
        madeOn(metadata.optString("created_at"))?.let { lines.add("Member since $it") }
        val numbers = ArrayList<String>()
        fun number(label: String, vararg keys: String, allowNegative: Boolean = false) {
            val value = keys.asSequence().mapNotNull { metadata.optString(it).toLongOrNull() }.firstOrNull() ?: return
            if (value < 0 && !allowNegative) return
            numbers.add(NumberFormat.getIntegerInstance().format(value) + " " + label)
        }
        when (json.optString("type")) {
            "steam" -> {
                number("Games", "game_count", "games_count", "games")
                number("Items", "item_count", "items_count", "items")
            }
            "reddit" -> number("Karma", "total_karma", allowNegative = true)
            "twitter" -> {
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
        if (numbers.isNotEmpty()) lines.add(numbers.joinToString("  "))
        return lines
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
        val PROFILE_NAMES = setOf("user", "connected_accounts", "mutual_guilds")

        /** A Gson reader's map of the JSON names it reads, found by type (R8 may rename it on the device). */
        val boundFields: Field? = ReflectiveTypeAdapterFactory.Adapter::class.java.declaredFields
            .firstOrNull { Map::class.java.isAssignableFrom(it.type) }?.apply { isAccessible = true }
    }
}
