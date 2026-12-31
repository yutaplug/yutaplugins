package com.github.yutaplug.fixes.fakenitro

import android.content.Context
import android.os.Bundle
import android.util.JsonReader
import android.util.JsonToken
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.stores.StoreStream
import com.discord.utilities.icon.IconUtils
import com.discord.utilities.uri.UriHandler
import com.discord.widgets.settings.profile.WidgetEditProfileBannerSheet
import com.discord.widgets.user.profile.UserProfileHeaderView
import com.discord.widgets.user.profile.UserProfileHeaderViewModel
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixAction
import com.github.yutaplug.fixes.FixOptionsPage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.Arrays

/**
 * Profile banners from USRBG (usrbg.is-hardly.online) for people without one of their own. Its list has over 200,000
 * people in 6 MB of JSON, so only their ids are kept, sorted, 8 bytes each. A picture's address needs nothing else.
 */
internal class UserBgFix :
    Fix(
        "UserBG",
        "UserBG banners",
        "Shows the profile banners people set in USRBG, a database made by its community, when they have none from " +
            "Nitro. Only people who use it see them, and its options tell how to get your own. Downloads its " +
            "list of about 3 MB once a day. Its website can see your IP address and whose banners you load.",
    ) {
    override val fixActions
        get() = listOf(
            FixAction(
                "Check for yours",
                "Downloads the list now (about 3 MB) instead of waiting for tomorrow, and tells you if your banner is in it.",
            ) {
                val me = StoreStream.getUsers().me.id
                Utils.showToast("Downloading the list…")
                Utils.threadPool.execute {
                    var found = false
                    val loaded = load(true) { found = Arrays.binarySearch(it, me) >= 0 }
                    DatabaseGuide.tellChecked("banner", if (loaded) found else null)
                }
            },
            DatabaseGuide.joinServer("Black Box", "ECg96KZ3Fh", "USRBG's server, where you ask for a banner."),
            FixAction("Open the guide", "The server's #usrbg-guide channel. Join the server first, or it can't open.") { context ->
                if (StoreStream.getGuilds().getGuild(SERVER) == null) {
                    Utils.showToast("Join the Black Box server first")
                } else {
                    UriHandler.INSTANCE.handle(context, "https://discord.com/channels/$SERVER/$GUIDE_CHANNEL", false, false, null)
                }
            },
        )

    override fun optionsPreview(context: Context): View = DatabaseGuide.view(
        context,
        "How it works" to
            "USRBG is a list of people's Discord accounts and the banners they chose. Fixes downloads the list once a " +
            "day, and loads someone's banner when you open their profile. A banner from Nitro always comes first, " +
            "also yours. People without USRBG don't see any of these.",
        "How to get your own" to
            "1. Join the Black Box server with the button below. It's USRBG's server.\n" +
            "2. Open the guide and ask for your banner the way it explains. Moderators look at each one by hand, so " +
            "it can take a while.\n" +
            "3. Once it's accepted, tap Check for yours and open your profile.",
    )

    @Volatile private var people = LongArray(0)

    // Lazy: the logger isn't there yet while this is made.
    private val list by lazy { OnlineList("userbg.bin", "$SITE/users", logger) }

    private fun load(now: Boolean, use: (LongArray) -> Unit = {}): Boolean =
        list.load({ from, to -> compact(from, to) }, now) {
            val read = read(it)
            if (started && current === this) people = read
            use(read)
        }

    /** While a profile's header is set up (main thread) and it's known whether they have a banner of their own. */
    private var inProfile = false

    override fun start(context: Context) {
        current = this
        Utils.threadPool.execute { load(false) }

        patchBannerSheet()
        val header = UserProfileHeaderView::class.java
        val loaded = UserProfileHeaderViewModel.ViewState.Loaded::class.java
        patcher.patch(
            header.getDeclaredMethod("updateViewState", loaded),
            object : XC_MethodHook() {
                override fun beforeHookedMethod(call: MethodHookParam) {
                    inProfile = (call.args[0] as UserProfileHeaderViewModel.ViewState.Loaded).isProfileLoaded
                }

                override fun afterHookedMethod(call: MethodHookParam) {
                    inProfile = false
                }
            },
        )
        // With an address from here, Discord makes room for the banner and loads it like any other.
        patcher.patch(
            IconUtils::class.java.getDeclaredMethod(
                "getForUserBanner",
                Long::class.javaPrimitiveType,
                String::class.java,
                Int::class.javaObjectType,
                Boolean::class.javaPrimitiveType,
            ),
            Hook { call ->
                if (!inProfile) return@Hook
                val userId = call.args[0] as Long
                call.result = ProfileSources.pick(ProfilePart.BANNER, userId, call.result as String?, addressOf(userId))
            },
        )
        // It's short enough for ART to compile it into this one, which would skip the hook.
        val configure = header.getDeclaredMethod("configureBanner", loaded)
        if (!XposedBridge.deoptimizeMethod(configure)) logger.warn("Could not run $configure interpreted")
    }

    /** Adds a row to the sheet for changing your banner, after Upload Banner: a copy of that one. */
    private fun patchBannerSheet() {
        patcher.patch(
            WidgetEditProfileBannerSheet::class.java.getDeclaredMethod("onViewCreated", View::class.java, Bundle::class.java),
            Hook { call ->
                val sheet = call.thisObject as WidgetEditProfileBannerSheet
                // A banner for one server can't come from USRBG.
                if (sheet.arguments?.containsKey("com.discord.intent.extra.EXTRA_GUILD_ID") == true) return@Hook
                try {
                    addRow(sheet, call.args[0] as View)
                } catch (e: Throwable) {
                    logger.error("Couldn't add USRBG to the banner sheet", e)
                }
            },
        )
    }

    private fun addRow(sheet: WidgetEditProfileBannerSheet, root: View) {
        val upload = root.findViewById<View>(Utils.getResId("banner_change_image_item_container", "id"))
        val list = upload.parent as ViewGroup
        val copy = LayoutInflater.from(list.context).inflate(Utils.getResId("widget_edit_profile_banner_sheet", "layout"), null)
        val row = copy.findViewById<ViewGroup>(upload.id)
        (row.parent as ViewGroup).removeView(row)
        val title = row.findViewById<TextView>(Utils.getResId("banner_change_image_item_title", "id"))
        val description = row.findViewById<TextView>(Utils.getResId("banner_change_image_item_description", "id"))
        row.removeView(row.findViewById(Utils.getResId("premium_upsell_button", "id")))
        // Discord looks its own row up by these.
        for (view in listOf(row, title, description)) view.id = View.NO_ID
        title.text = "USRBG Banner"
        description.text = if (addressOf(StoreStream.getUsers().me.id) != null) {
            "You have one. It's shown to people who use USRBG while you have no banner from Nitro."
        } else {
            "Get a banner without Nitro that people who use USRBG can see. Tap to see how."
        }
        row.setOnClickListener {
            sheet.dismiss()
            Utils.openPageWithProxy(it.context, FixOptionsPage(plugin, this))
        }
        list.addView(row, list.indexOfChild(upload) + 1)
    }

    override fun stop(context: Context) {
        current = null
        people = LongArray(0)
        inProfile = false
    }

    private fun addressOf(userId: Long): String? =
        if (Arrays.binarySearch(people, userId) >= 0) "$SITE/usrbg/v2/$userId" else null

    /** {..., "users": {"user id": "version", ...}} as the number of ids and the ids, sorted. */
    private fun compact(from: InputStream, to: OutputStream) {
        var ids = LongArray(250_000)
        var count = 0
        JsonReader(from.reader()).use { json ->
            json.beginObject()
            while (json.hasNext()) {
                if (json.nextName() != "users" || json.peek() != JsonToken.BEGIN_OBJECT) {
                    json.skipValue()
                    continue
                }
                json.beginObject()
                while (json.hasNext()) {
                    val id = json.nextName().toLongOrNull()
                    json.skipValue()
                    if (id == null) continue
                    if (count == ids.size) ids = ids.copyOf(count * 2)
                    ids[count++] = id
                }
                json.endObject()
            }
            json.endObject()
        }
        if (count == 0) throw IllegalStateException("Nobody in it")
        Arrays.sort(ids, 0, count)
        val out = DataOutputStream(to)
        out.writeInt(count)
        var at = 0
        while (at < count) out.writeLong(ids[at++])
        out.flush()
    }

    private fun read(file: File): LongArray = DataInputStream(file.inputStream().buffered()).use { data ->
        val count = data.readInt()
        if (count <= 0 || file.length() != 4L + count * 8L) throw IllegalStateException("The file is damaged")
        val ids = LongArray(count)
        var at = 0
        while (at < count) ids[at++] = data.readLong()
        ids
    }

    companion object {
        private const val SITE = "https://usrbg.is-hardly.online"

        /** Black Box, and its #usrbg-guide. */
        private const val SERVER = 449175561529589761L
        private const val GUIDE_CHANNEL = 886287835018178560L

        private var current: UserBgFix? = null

        /** [userId]'s banner from the list, if they have one and the fix is on. */
        fun bannerOf(userId: Long): String? = current?.addressOf(userId)
    }
}
