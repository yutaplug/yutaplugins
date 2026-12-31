package com.github.yutaplug.fixes.fakenitro

import android.content.Context
import android.os.Looper
import android.util.JsonReader
import android.util.JsonToken
import android.view.View
import android.widget.ImageView
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.api.channel.Channel
import com.discord.api.channel.ChannelUtils
import com.discord.models.member.GuildMember
import com.discord.models.user.User
import com.discord.stores.StoreStream
import com.discord.utilities.accessibility.AccessibilityUtils
import com.discord.utilities.icon.IconUtils
import com.discord.utilities.images.MGImages
import com.discord.views.user.UserAvatarPresenceView
import com.discord.widgets.channels.memberlist.adapter.ChannelMembersListAdapter
import com.discord.widgets.channels.memberlist.adapter.ChannelMembersListViewHolderMember
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixAction
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.RoundAnimated
import de.robv.android.xposed.XC_MethodHook
import java.io.File
import java.util.WeakHashMap

/**
 * Profile pictures from UserPFP (userpfp.github.io), a list of a few thousand people's own pictures, nearly all large
 * GIFs. So they're only shown in profiles, unless [everywhere] is on.
 */
internal class UserPfpFix :
    Fix(
        "UserPFP",
        "UserPFP avatars",
        "Shows the profile pictures people set in UserPFP, a database made by its community, in their profiles. Only " +
            "people who use UserPFP see them, and its options tell how to get your own. The pictures come from " +
            "other websites, which can see your IP address.",
    ) {
    private val everywhere = FixOption(
        "userPfpEverywhere",
        "Also outside of profiles",
        "Shows them in chat, the member list and DMs too. They're often GIFs of several megabytes, so this can use a " +
            "lot of data and make the app lag.",
        false,
    )

    override val fixOptions get() = listOf(everywhere)

    override val fixActions
        get() = listOf(
            FixAction(
                "Check for yours",
                "Downloads the list now instead of waiting for tomorrow, and tells you if your picture is in it.",
            ) {
                val me = StoreStream.getUsers().me.id
                Utils.showToast("Downloading the list…")
                Utils.threadPool.execute {
                    var found = false
                    val loaded = load(true) { found = me in it }
                    DatabaseGuide.tellChecked("picture", if (loaded) found else null)
                }
            },
            DatabaseGuide.joinServer("UserPFP", "userpfp-1129784704267210844", "Where you ask for a picture and get help with it."),
        )

    override fun optionsPreview(context: Context): View = DatabaseGuide.view(
        context,
        "How it works" to
            "UserPFP is a public list of people's Discord accounts and the pictures they chose, most of them GIFs. " +
            "Fixes downloads it once a day and shows those pictures instead of the real ones. Someone's avatar for " +
            "one server is left alone. Your real avatar doesn't change, so people without UserPFP still see that one.",
        "How to get your own" to
            "1. Join the UserPFP server with the button below.\n" +
            "2. Send in your picture there, the way its channels explain. The UserPFP team looks at each one.\n" +
            "3. Once it's accepted, tap Check for yours and open your profile.",
    )

    // Lazy: the logger isn't there yet while this is made.
    private val list by lazy { OnlineList("userpfp.json", ADDRESS, logger) }

    private fun load(now: Boolean, use: (Map<Long, String>) -> Unit = {}): Boolean =
        list.load({ from, to -> from.copyTo(to) }, now) {
            val read = read(it)
            if (started && current === this) pictures = read
            use(read)
        }

    @Volatile private var pictures: Map<Long, String> = emptyMap()

    /** What each profile's avatar shows from the list, so that it isn't loaded again with every update. */
    private val shown = WeakHashMap<View, String>()

    override fun start(context: Context) {
        current = this
        Utils.threadPool.execute { load(false) }
        if (isOptionOn(everywhere)) patchEverywhere() else patchProfiles()
    }

    override fun stop(context: Context) {
        current = null
        pictures = emptyMap()
        shown.clear()
    }

    private fun patchEverywhere() {
        patcher.patch(
            IconUtils::class.java.getDeclaredMethod(
                "getForUser",
                Long::class.javaObjectType,
                String::class.java,
                Int::class.javaObjectType,
                Boolean::class.javaPrimitiveType,
                Int::class.javaObjectType,
            ),
            PreHook { call ->
                val userId = call.args[0] as Long?
                val picture = pictures[userId] ?: return@PreHook
                if (userId != ownFor || Looper.myLooper() != Looper.getMainLooper()) call.result = picture
            },
        )
        patcher.patch(
            UserAvatarPresenceView::class.java.getDeclaredMethod("a", UserAvatarPresenceView.a::class.java),
            object : XC_MethodHook() {
                override fun beforeHookedMethod(call: MethodHookParam) {
                    val userId = (call.args[0] as UserAvatarPresenceView.a).a.id
                    if (showsOwn(call.thisObject as View, userId)) ownFor = userId
                }

                override fun afterHookedMethod(call: MethodHookParam) {
                    ownFor = null
                }
            },
        )
        keepRound()
    }

    /** Whose avatar is being set up with the one from Discord, on the main thread. */
    @Volatile private var ownFor: Long? = null

    /** Whether [view] is the avatar of a profile that was switched to the one from Discord ([ProfileSources]). */
    private fun showsOwn(view: View, userId: Long) =
        ProfileSources.isSwitched(ProfilePart.AVATAR, userId) && view.id == profileAvatarId

    private val profileAvatarId by lazy { Utils.getResId("large_avatar", "id") }

    /** Most of the pictures are GIFs, which Discord can't round where it expects still ones: people, DMs and members. */
    private fun keepRound() {
        patcher.patch(
            IconUtils::class.java.declaredMethods.first {
                val types = it.parameterTypes
                it.name == "setIcon" && types.size == 9 && types[8] == GuildMember::class.java
            },
            Hook { call ->
                if (pictures.containsKey(call.args[2] as Long?)) RoundAnimated.apply(call.args[0] as View)
            },
        )
        patcher.patch(
            IconUtils::class.java.getDeclaredMethod(
                "setIcon",
                ImageView::class.java,
                Channel::class.java,
                Int::class.javaPrimitiveType,
                MGImages.ChangeDetector::class.java,
            ),
            Hook { call ->
                val person: User? = (call.args[1] as Channel?)?.let { ChannelUtils.a(it) }
                if (person != null && pictures.containsKey(person.id)) RoundAnimated.apply(call.args[0] as View)
            },
        )
        val avatarId = Utils.getResId("channel_members_list_item_avatar", "id")
        patcher.patch(
            ChannelMembersListViewHolderMember::class.java.declaredMethods.first { it.name == "bind" },
            Hook { call ->
                val row = call.args[0] as ChannelMembersListAdapter.Item.Member
                if (!pictures.containsKey(row.userId)) return@Hook
                (call.thisObject as RecyclerView.ViewHolder).itemView.findViewById<View>(avatarId)?.let(RoundAnimated::apply)
            },
        )
    }

    private fun patchProfiles() {
        patcher.patch(
            UserAvatarPresenceView::class.java.getDeclaredMethod("a", UserAvatarPresenceView.a::class.java),
            Hook { call ->
                val view = call.thisObject as UserAvatarPresenceView
                val state = call.args[0] as UserAvatarPresenceView.a
                val user = state.a
                val picture = pictures[user.id]
                // A picture for this server only, or one just picked in the profile editor, stays.
                if (picture == null || state.e?.hasAvatar() == true || user.avatar?.startsWith("data:") == true) {
                    shown.remove(view)
                    return@Hook
                }
                if (showsOwn(view, user.id)) {
                    // Discord thinks its picture is still there, so it doesn't load it again.
                    if (shown.remove(view) == null) return@Hook
                    try {
                        val own = IconUtils.getForUser(user, !AccessibilityUtils.INSTANCE.isReducedMotionEnabled, null)
                        load(view.findViewById(Utils.getResId("avatar", "id")), own, onAvatar.newInstance(view, own))
                    } catch (e: Throwable) {
                        logger.error("Couldn't show the picture from Discord", e)
                    }
                    return@Hook
                }
                val key = "${user.id} ${user.avatar} $picture"
                if (shown.put(view, key) == key) return@Hook
                try {
                    show(view, picture, IconUtils.getForUser(user, false, null))
                } catch (e: Throwable) {
                    logger.error("Couldn't show a UserPFP picture", e)
                }
            },
        )
    }

    /**
     * Loads [picture] in the avatar the way Discord does. That stops [own] from loading, which the profile's color is
     * taken from, so it's loaded in the view of no size that Discord has for that.
     */
    private fun show(view: UserAvatarPresenceView, picture: String, own: String) {
        val avatar = view.findViewById<SimpleDraweeView>(Utils.getResId("avatar", "id"))
        load(avatar, picture, onAvatar.newInstance(view, picture))
        val still = view.findViewById<SimpleDraweeView>(Utils.getResId("static_avatar", "id")) ?: return
        load(still, own, onStill.newInstance(view, own))
    }

    private fun load(into: SimpleDraweeView, address: String, setUp: Any) {
        val size = Utils.getResId("avatar_size_unrestricted", "dimen")
        setIcon.invoke(null, into, address, size, setUp, MGImages.AlwaysUpdateChangeDetector.INSTANCE)
    }

    /**
     * What Discord gives the two loads, which tell the profile when the pictures are there. They're lambda classes,
     * which can't be named or passed as functions from here.
     */
    private val onAvatar by lazy { lambda("c") }
    private val onStill by lazy { lambda("d") }

    private fun lambda(name: String) = Class.forName("${UserAvatarPresenceView::class.java.name}\$$name")
        .getDeclaredConstructor(UserAvatarPresenceView::class.java, String::class.java)
        .apply { isAccessible = true }

    private val setIcon by lazy {
        IconUtils::class.java.declaredMethods.first {
            val types = it.parameterTypes
            it.name == "setIcon" && types.size == 5 && types[1] == String::class.java &&
                types[4] == MGImages.ChangeDetector::class.java
        }
    }

    /** {"avatars": {"user id": "address", ...}, ...} */
    private fun read(file: File): Map<Long, String> {
        val out = HashMap<Long, String>()
        JsonReader(file.reader()).use { json ->
            json.beginObject()
            while (json.hasNext()) {
                if (json.nextName() != "avatars") {
                    json.skipValue()
                    continue
                }
                json.beginObject()
                while (json.hasNext()) {
                    val id = json.nextName().toLongOrNull()
                    if (id == null || json.peek() != JsonToken.STRING) {
                        json.skipValue()
                        continue
                    }
                    val address = json.nextString()
                    if (address.startsWith("https://")) out[id] = address
                }
                json.endObject()
            }
            json.endObject()
        }
        if (out.isEmpty()) throw IllegalStateException("No pictures in it")
        return out
    }

    companion object {
        private const val ADDRESS = "https://userpfp.github.io/UserPFP/source/data.json"

        private var current: UserPfpFix? = null

        /** [userId]'s picture from the list, if they have one and the fix is on. */
        fun pictureOf(userId: Long): String? = current?.pictures?.get(userId)
    }
}
