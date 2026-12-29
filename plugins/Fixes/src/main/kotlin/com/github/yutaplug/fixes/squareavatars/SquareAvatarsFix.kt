package com.github.yutaplug.fixes.squareavatars

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.models.member.GuildMember
import com.discord.stores.StoreVoiceParticipants
import com.discord.utilities.icon.IconUtils
import com.discord.utilities.images.MGImages
import com.discord.views.CutoutView
import com.discord.views.PileView
import com.discord.views.VoiceUserView
import com.discord.views.user.UserAvatarPresenceView
import com.discord.views.user.UserSummaryView
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixChoice
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.OpenActivities
import com.github.yutaplug.fixes.ThemeUi
import de.robv.android.xposed.XC_MethodHook

/**
 * Avatars as squares with corners of a chosen roundness. Discord loads nearly all of them through two functions, which
 * run once for each picture put in a view, so that's where they get their shape ([AvatarShape]). What Discord draws
 * around avatars as a circle follows ([AvatarCircle], [OverlapCut]), and so do Device status' rings.
 */
internal class SquareAvatarsFix :
    Fix(
        "SquareAvatars",
        "Square avatars",
        "Profile pictures and group DM icons are squares instead of circles, and so are the rings around them, like " +
            "those of Device status. Pick where, and how rounded their corners are, in the options.",
    ) {
    private val places = linkedMapOf(
        AvatarPlace.CHAT to place("Chat", "In chat", "Messages, replies and threads."),
        AvatarPlace.MEMBERS to place("Members", "In the member list", "The people in a server or group DM."),
        AvatarPlace.DMS to place("Dms", "In DMs", "Your list of DMs, and unread ones in the server list."),
        AvatarPlace.FRIENDS to place("Friends", "In the friends list", "Your friends, friend requests and suggestions."),
        AvatarPlace.PROFILES to place("Profiles", "On profiles", "The big picture, and mutual friends."),
        AvatarPlace.SETTINGS to place("Settings", "In User Settings", "Your own picture at the top."),
        AvatarPlace.BOTTOM_BAR to place("Tab", "On your avatar in the bottom bar", "The tab that opens User Settings."),
        AvatarPlace.CALLS to place("Calls", "In calls and voice channels", "With the ring around who's speaking."),
        AvatarPlace.ELSEWHERE to
            place("Elsewhere", "Everywhere else", "Like search, reactions, menus and small rows of avatars."),
    )

    private fun place(key: String, title: String, description: String) =
        FixOption("squareAvatars$key", title, description, true)

    override val fixOptions get() = places.values.toList()

    private val corners = FixChoice(
        "squareAvatarsCorners",
        "Corner radius",
        "How rounded the corners are, compared to the avatar's size. 50% would be a circle.",
        listOf(
            "Square (0%)" to "0",
            "5%" to "5",
            "10%" to "10",
            "15%" to "15",
            "20%" to "20",
            "25%" to "25",
            "Like newer Discord's server icons (30%)" to "30",
            "35%" to "35",
            "40%" to "40",
            "45%" to "45",
        ),
        "20",
    )

    override val fixChoices get() = listOf(corners)

    private val pictureId by lazy { ThemeUi.resourceId("avatar", "id") }
    private val borderId by lazy { ThemeUi.resourceId("avatar_cutout", "id") }
    private val pilePictureId by lazy { ThemeUi.resourceId("pileItemImage", "id") }
    private val pileBackId by lazy { ThemeUi.resourceId("pileItemBg", "id") }

    /** The views that only ever show someone's avatar, also when its link doesn't look like one (UserPFP's). */
    private var avatarIds = IntArray(0)

    /** The small rows of pictures that are people. The others are servers and emojis. */
    private var pileIds = IntArray(0)

    override fun start(context: Context) {
        avatarIds = idsOf(
            "channel_members_list_item_avatar", "chat_list_adapter_item_text_avatar", "voice_user_avatar",
            "channels_list_item_private_avatar", "friends_list_item_avatar", "channels_item_voice_user_avatar",
            "chat_list_adapter_item_text_decorator_avatar", "guilds_item_dm_avatar",
        )
        pileIds = idsOf("avatars_pile_view", "activity_participant_avatars", "participant_avatars")
        change()
        patchLoading()
        patchAround()
    }

    override fun stop(context: Context) {
        AvatarShape.change(null, emptySet())
        reshapeOpen()
    }

    override fun onChoiceChanged(choice: FixChoice) = change()

    override fun onOptionChanged(option: FixOption) = change()

    private fun change() {
        AvatarShape.change((choiceOf(corners).toIntOrNull() ?: 20) / 100f, places.filterValues(::isOptionOn).keys)
        reshapeOpen()
    }

    private fun idsOf(vararg names: String) = IntArray(names.size) { ThemeUi.resourceId(names[it], "id") }

    /** Highest priority: Always animate loads animated avatars itself, and then the hooks after its own are skipped. */
    private fun patchLoading() {
        patcher.patch(
            IconUtils::class.java.declaredMethods.first {
                val types = it.parameterTypes
                it.name == "setIcon" && types.size == 9 && types[8] == GuildMember::class.java
            },
            object : XC_MethodHook(PRIORITY_HIGHEST) {
                override fun beforeHookedMethod(param: MethodHookParam) = AvatarShape.apply(param.args[0] as View)
            },
        )
        // Anything with a link: DMs, the member list, profiles and calls, but also servers' icons.
        patcher.patch(
            IconUtils::class.java.declaredMethods.first {
                val types = it.parameterTypes
                it.name == "setIcon" && types.size == 5 && types[1] == String::class.java &&
                    types[2] == Integer.TYPE && types[4] == MGImages.ChangeDetector::class.java
            },
            object : XC_MethodHook(PRIORITY_HIGHEST) {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val view = param.args[0] as ImageView
                    val link = param.args[1] as String?
                    if (link != null && AvatarShape.isAvatar(link) || isOneOf(view.id, avatarIds)) {
                        AvatarShape.apply(view)
                    } else if (AvatarShape.isOn(view) && link?.startsWith("data:") != true) {
                        // Reused for something else. A data link is an avatar that was just picked.
                        AvatarShape.undo(view)
                    }
                }
            },
        )
    }

    private fun patchAround() {
        patcher.patch(
            UserAvatarPresenceView::class.java.getDeclaredMethod("a", UserAvatarPresenceView.a::class.java),
            Hook { call -> shapeProfile(call.thisObject as View) },
        )
        // Each time someone in a call starts or stops speaking.
        patcher.patch(
            VoiceUserView::class.java.declaredMethods.first {
                it.name == "setVoiceState" && it.parameterTypes[0] != StoreVoiceParticipants.VoiceUser::class.java
            },
            Hook { call -> shapeRing(call.thisObject as View) },
        )
        patcher.patch(
            UserSummaryView::class.java.getDeclaredMethod("a", List::class.java, java.lang.Boolean.TYPE),
            Hook { call -> cut(call.thisObject as ViewGroup) },
        )
        patcher.patch(
            PileView::class.java.getDeclaredMethod("setItems", Collection::class.java),
            Hook { call -> shapePile(call.thisObject as ViewGroup) },
        )
    }

    /** The avatar on profiles, in User Settings and in the bottom bar, with the border behind it. */
    private fun shapeProfile(view: View) {
        val picture = view.findViewById<View>(pictureId) ?: return
        val place = AvatarPlace.of(picture)
        AvatarShape.apply(picture, place)
        val border = view.findViewById<ImageView>(borderId) ?: return
        val circle = border.drawable ?: return
        val shaped = AvatarShape.follow(circle, place)
        if (shaped !== circle) border.setImageDrawable(shaped)
    }

    private fun shapeRing(view: View) {
        val circle = view.background ?: return
        val shaped = AvatarShape.follow(circle, AvatarPlace.CALLS)
        if (shaped !== circle) view.background = shaped
    }

    private fun shapePile(pile: ViewGroup) {
        if (!isOneOf(pile.id, pileIds)) return
        var i = 0
        while (i < pile.childCount) {
            val item = pile.getChildAt(i++)
            AvatarShape.apply(item.findViewById(pilePictureId) ?: continue, AvatarPlace.ELSEWHERE)
            item.findViewById<View>(pileBackId)?.let { AvatarShape.apply(it, AvatarPlace.ELSEWHERE) }
        }
        cut(pile)
    }

    private fun cut(row: ViewGroup) {
        var i = 0
        while (i < row.childCount) (row.getChildAt(i++) as? CutoutView)?.let(OverlapCut::on)
    }

    /** What's on screen already, here and behind the settings. */
    private fun reshapeOpen() {
        Utils.mainThread.post {
            for (screen in OpenActivities.all()) reshape(screen.window?.peekDecorView() ?: continue)
        }
    }

    /** Whether there's an avatar in [view]. Lists with one are filled again, for the rows they keep aside. */
    private fun reshape(view: View): Boolean {
        val on = AvatarShape.corner != null
        when (view) {
            is UserAvatarPresenceView -> {
                if (on) shapeProfile(view)
                return true
            }
            is SimpleDraweeView -> {
                if (!isOneOf(view.id, avatarIds)) return AvatarShape.isOn(view)
                if (on) AvatarShape.apply(view)
                return true
            }
            is VoiceUserView -> if (on) shapeRing(view)
            is CutoutView -> {
                val style = view.style
                // Makes its path again.
                if (style is OverlapCut) view.setStyle(style)
            }
        }
        if (view !is ViewGroup) return false
        var found = false
        var i = 0
        while (i < view.childCount) if (reshape(view.getChildAt(i++))) found = true
        if (found && view is RecyclerView) view.adapter?.notifyDataSetChanged()
        return found
    }

    private fun isOneOf(id: Int, ids: IntArray): Boolean {
        if (id == View.NO_ID || id == 0) return false
        var i = 0
        while (i < ids.size) if (ids[i++] == id) return true
        return false
    }
}
