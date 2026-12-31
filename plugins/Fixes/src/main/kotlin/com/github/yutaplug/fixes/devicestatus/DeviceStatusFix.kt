package com.github.yutaplug.fixes.devicestatus

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.api.channel.ChannelUtils
import com.discord.databinding.WidgetHomeBinding
import com.discord.models.presence.Presence
import com.discord.stores.StoreStream
import com.discord.stores.StoreUserPresence
import com.discord.utilities.presence.PresenceUtils
import com.discord.views.StatusView
import com.discord.views.user.UserAvatarPresenceView
import com.discord.widgets.channels.list.WidgetChannelsListAdapter
import com.discord.widgets.channels.list.items.ChannelListItem
import com.discord.widgets.channels.list.items.ChannelListItemPrivate
import com.discord.widgets.channels.memberlist.adapter.ChannelMembersListAdapter
import com.discord.widgets.channels.memberlist.adapter.ChannelMembersListViewHolderMember
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemMessage
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.discord.widgets.chat.list.entries.MessageEntry
import com.discord.widgets.friends.FriendsListViewModel
import com.discord.widgets.friends.WidgetFriendsListAdapter
import com.discord.widgets.home.WidgetHome
import com.discord.widgets.home.WidgetHomeHeaderManager
import com.discord.widgets.home.WidgetHomeModel
import com.discord.widgets.user.profile.UserProfileHeaderView
import com.discord.widgets.user.profile.UserProfileHeaderViewModel
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixChoice
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.OpenActivities
import com.github.yutaplug.fixes.ThemeUi
import java.util.WeakHashMap

/**
 * Shows the devices someone is on ([Devices]), in their status's color, in the places picked in its options.
 *
 * On the status dot: every dot in the app is a [StatusView], filled by `setPresence` (member list, DMs, friends,
 * profiles, the title bar), so there's one hook. It shows one device: the one whose status is shown, the computer
 * first. Streaming, offline and invisible keep Discord's own icons.
 *
 * Next to names: all of them, as the drawable at the end of the name's view ([DeviceRow]). Discord only sets the text
 * of those views, so it doesn't get in the way, a long name is cut off before it, and it stays when another fix sets
 * the text again. Bots are left out: they're always "in a browser". Chat isn't a place, since its rows don't come
 * with a status, and Discord doesn't send everyone's in big servers.
 *
 * Around avatars: a ring in their status's color ([StatusRings]), in the places picked for it. In chat it's the status
 * Discord knows, if any.
 *
 * The color is a color filter, not a tint: Themes and Themer swap a tint's color (`ColorStateList.getColorForState`)
 * when a theme changes one of Discord's colors with the same value, which they don't do to Discord's own dots. Some
 * people want the theme's colors and some don't, so that's an option ([StatusColors]).
 */
internal class DeviceStatusFix :
    Fix(
        "BetterStatusIndicators",
        "Device status",
        "Shows the devices someone is on (phone, computer, browser, console or VR headset) in their status's color. " +
            "Its options pick where: on the status dot, or next to names. Avatars can have a ring in that color too.",
    ) {
    private val onDot = FixOption(
        "deviceStatusDot",
        "On the status dot",
        "The dot turns into their device. When off, dots look like they always do in Discord.",
        true,
    )
    private val inMembers = nameOption("deviceStatusMembers", "Next to names in the member list")
    private val inDms = FixOption(
        "deviceStatusDms",
        "Next to names in DMs",
        "Shows an icon for each device they're on, in the list and at the top of the chat.",
        false,
    )
    private val inFriends = nameOption("deviceStatusFriends", "Next to names in the friends list")
    private val onProfiles = nameOption("deviceStatusProfiles", "Next to names on profiles")

    private fun nameOption(key: String, title: String) =
        FixOption(key, title, "Shows an icon for each device they're on.", false)

    private val themeColors = FixOption(
        "deviceStatusThemeColors",
        "Your theme's colors",
        "The icons, and the rings below, use your theme's green, yellow and red. Works with Themes and Themer.",
        false,
    )

    private val ringMembers = ringOption("statusRingMembers", "In the member list", "Rings around avatars")
    private val ringDms = ringOption("statusRingDms", "In DMs")
    private val ringFriends = ringOption("statusRingFriends", "In the friends list")
    private val ringChat = FixOption(
        "statusRingChat",
        "In chat",
        "Discord doesn't send everyone's status in big servers, so some people have none there.",
        false,
    )
    private val ringProfiles = ringOption("statusRingProfiles", "On profiles")
    private val ringSettings = ringOption("statusRingSettings", "In User Settings")
    private val ringTab = ringOption("statusRingTab", "On your avatar in the bottom bar")
    private val ringsOutside = FixOption(
        "statusRingOutside",
        "Outside the picture",
        "Rings go around avatars instead of covering their edge. Avatars with a decoration keep theirs inside.",
        false,
    )

    private fun ringOption(key: String, title: String, header: String? = null) =
        FixOption(key, title, "Shows a ring in the status's color. Offline people have none.", false, header = header)

    override val fixOptions
        get() = listOf(
            onDot, inMembers, inDms, inFriends, onProfiles, themeColors,
            ringMembers, ringDms, ringFriends, ringChat, ringProfiles, ringSettings, ringTab, ringsOutside,
        )

    private val ringThickness = FixChoice(
        "statusRingThickness",
        "Ring thickness",
        "How thick the rings around avatars are.",
        listOf("Thin" to "0.5", "Normal" to "1", "Thick" to "1.5", "Very thick" to "2"),
        "1",
    )

    override val fixChoices get() = listOf(ringThickness)

    /** The rings on screen are only drawn again. */
    override fun onChoiceChanged(choice: FixChoice) = readThickness()

    private fun readThickness() {
        rings.thickness = choiceOf(ringThickness).toFloatOrNull() ?: 1f
    }

    private val memberAvatarId by lazy { Utils.getResId("channel_members_list_item_avatar", "id") }
    private val dmAvatarId by lazy { Utils.getResId("channels_list_item_private_avatar", "id") }
    private val friendAvatarId by lazy { Utils.getResId("friends_list_item_avatar", "id") }
    private val chatAvatarId by lazy { Utils.getResId("chat_list_adapter_item_text_avatar", "id") }
    private val settingsHeaderId by lazy { Utils.getResId("user_settings_profile_header_view", "id") }
    private val tabAvatarId by lazy { Utils.getResId("tabs_host_bottom_nav_user_avatar_presence_view", "id") }

    private val largeAvatarId by lazy { Utils.getResId("large_avatar", "id") }

    /** The picture in Discord's avatar with a status. "avatar" is more than one type's name. */
    private val pictureId by lazy { ThemeUi.resourceId("avatar", "id") }
    private val rings = StatusRings()

    private val memberNameId by lazy { Utils.getResId("channel_members_list_item_name", "id") }
    private val dmNameId by lazy { Utils.getResId("channels_list_item_private_name", "id") }
    private val friendNameId by lazy { Utils.getResId("friends_list_item_name", "id") }
    private val headerNameId by lazy { Utils.getResId("user_profile_header_primary_name", "id") }
    private val usernameTextId by lazy { Utils.getResId("username_text", "id") }
    private val titleDotId by lazy { Utils.getResId("toolbar_presence", "id") }

    private var icons = DeviceIcons(null)
    private val consoles by lazy { ConsoleStatuses(logger) }

    /** Dots this colored, to clear when the fix stops. Weak: views come and go with their screens. */
    private val colored = WeakHashMap<StatusView, Boolean>()

    /** Names this gave icons, the same way. */
    private val named = WeakHashMap<TextView, Boolean>()

    override fun start(context: Context) {
        icons = DeviceIcons(resources)
        StatusColors.fromTheme = isOptionOn(themeColors)
        consoles.start(patcher)
        readThickness()
        rings.outside = isOptionOn(ringsOutside)
        if (isOptionOn(onDot)) {
            patcher.patch(
                StatusView::class.java.getDeclaredMethod("setPresence", Presence::class.java),
                Hook { call -> showOnDot(call.thisObject as StatusView, call.args[0] as Presence?) },
            )
        }
        if (isOptionOn(inMembers) || isOptionOn(ringMembers)) patchMembers()
        if (isOptionOn(inDms) || isOptionOn(ringDms)) patchDms()
        if (isOptionOn(inDms)) patchDmTitle()
        if (isOptionOn(inFriends) || isOptionOn(ringFriends)) patchFriends()
        if (isOptionOn(onProfiles)) patchProfiles()
        if (isOptionOn(ringChat)) patchChat()
        if (isOptionOn(ringProfiles) || isOptionOn(ringSettings) || isOptionOn(ringTab)) patchAvatars()
        redrawLists()
    }

    override fun stop(context: Context) {
        consoles.stop()
        // Their next setPresence redraws Discord's own icon, but nothing would take the color away again.
        for (view in ArrayList(colored.keys)) view.colorFilter = null
        colored.clear()
        for (name in ArrayList(named.keys)) showNextTo(name, 0, 0)
        named.clear()
        rings.clear()
        redrawLists()
    }

    // region Rings around avatars

    private fun patchChat() {
        patcher.patch(
            WidgetChatListAdapterItemMessage::class.java.getDeclaredMethod("onConfigure", Integer.TYPE, ChatListEntry::class.java),
            Hook { call ->
                val entry = call.args[1] as? MessageEntry ?: return@Hook
                // Messages under another of the same person have no avatar.
                val avatar = (call.thisObject as WidgetChatListAdapterItemMessage).itemView.findViewById<View>(chatAvatarId)
                    ?: return@Hook
                rings.showInChat(avatar, entry.message.author?.id ?: 0L)
            },
        )
        // Once for each batch of changes, not for each person's.
        patcher.patch(
            StoreUserPresence::class.java.getDeclaredMethod("snapshotData"),
            Hook { rings.statusesChanged() },
        )
    }

    /** Profiles, User Settings and the bottom bar have the same view, filled when a screen opens or a status changes. */
    private fun patchAvatars() {
        patcher.patch(
            UserAvatarPresenceView::class.java.getDeclaredMethod("a", UserAvatarPresenceView.a::class.java),
            Hook { call -> showAround(call.thisObject as UserAvatarPresenceView, (call.args[0] as UserAvatarPresenceView.a).b) },
        )
        Utils.mainThread.post {
            // Your own are there already.
            val mine = StatusRings.presenceOf(StoreStream.getUsers().me.id)
            for (screen in OpenActivities.all()) {
                val root = screen.window?.peekDecorView() ?: continue
                for (id in intArrayOf(settingsHeaderId, tabAvatarId)) {
                    val found = root.findViewById<View>(id) ?: continue
                    val avatar = found as? UserAvatarPresenceView ?: found.findViewById(largeAvatarId) ?: continue
                    showAround(avatar, mine)
                }
            }
        }
    }

    private fun showAround(view: UserAvatarPresenceView, presence: Presence?) {
        val option = when {
            view.id == tabAvatarId -> ringTab
            isInSettings(view) -> ringSettings
            else -> ringProfiles
        }
        if (isOptionOn(option)) rings.show(view.findViewById<View>(pictureId) ?: return, presence)
    }

    private fun isInSettings(view: View): Boolean {
        var parent = view.parent as? View
        while (parent != null) {
            if (parent is UserProfileHeaderView) return parent.id == settingsHeaderId
            parent = parent.parent as? View
        }
        return false
    }

    // endregion

    // region Next to names

    private fun patchMembers() {
        val ring = isOptionOn(ringMembers)
        val names = isOptionOn(inMembers)
        patcher.patch(
            ChannelMembersListViewHolderMember::class.java.getDeclaredMethod(
                "bind",
                ChannelMembersListAdapter.Item.Member::class.java,
                Function0::class.java,
            ),
            Hook { call ->
                val item = call.args[0] as ChannelMembersListAdapter.Item.Member
                val row = (call.thisObject as ChannelMembersListViewHolderMember).itemView
                if (ring) row.findViewById<View>(memberAvatarId)?.let { rings.show(it, item.presence) }
                if (!names) return@Hook
                val name = row.findViewById<View>(memberNameId)?.findViewById<TextView>(usernameTextId) ?: return@Hook
                showInList(name, if (item.isBot) null else item.presence)
            },
        )
    }

    private fun patchDms() {
        val ring = isOptionOn(ringDms)
        val names = isOptionOn(inDms)
        patcher.patch(
            WidgetChannelsListAdapter.ItemChannelPrivate::class.java.getDeclaredMethod(
                "onConfigure",
                Integer.TYPE,
                ChannelListItem::class.java,
            ),
            Hook { call ->
                val item = call.args[1] as? ChannelListItemPrivate ?: return@Hook
                val row = (call.thisObject as WidgetChannelsListAdapter.ItemChannelPrivate).itemView
                if (ring) row.findViewById<View>(dmAvatarId)?.let { rings.show(it, item.presence) }
                if (!names) return@Hook
                val name = row.findViewById<TextView>(dmNameId) ?: return@Hook
                // A group has no presence.
                val presence = item.presence
                showInList(name, if (presence == null || ChannelUtils.a(item.channel)?.isBot == true) null else presence)
            },
        )
    }

    /** The name at the top of the chat. Runs when another chat opens and when something about it changes. */
    private fun patchDmTitle() {
        val dot = isOptionOn(onDot)
        patcher.patch(
            WidgetHomeHeaderManager::class.java.getDeclaredMethod(
                "configure",
                WidgetHome::class.java,
                WidgetHomeModel::class.java,
                WidgetHomeBinding::class.java,
            ),
            Hook { call ->
                val title = (call.args[0] as WidgetHome).actionBarTitleLayout ?: return@Hook
                val model = call.args[1] as WidgetHomeModel
                val person = model.channel?.let { ChannelUtils.a(it) }
                // Every channel has the same title, so elsewhere the icons are taken away.
                val presence = if (person == null || person.isBot) null else model.dmPresence
                showInList(title.title, presence)
                // The dot is one of the same devices then, unless they're streaming. Discord shows it again each time.
                if (dot && presence != null && named.containsKey(title.title) &&
                    PresenceUtils.INSTANCE.getStreamingActivity(presence) == null
                ) {
                    title.findViewById<View>(titleDotId)?.visibility = View.GONE
                }
            },
        )
    }

    private fun patchFriends() {
        val ring = isOptionOn(ringFriends)
        val names = isOptionOn(inFriends)
        patcher.patch(
            WidgetFriendsListAdapter.ItemUser::class.java.getDeclaredMethod(
                "onConfigure",
                Integer.TYPE,
                FriendsListViewModel.Item::class.java,
            ),
            Hook { call ->
                val item = call.args[1] as? FriendsListViewModel.Item.Friend ?: return@Hook
                val row = (call.thisObject as WidgetFriendsListAdapter.ItemUser).itemView
                if (ring) row.findViewById<View>(friendAvatarId)?.let { rings.show(it, item.presence) }
                if (!names) return@Hook
                val name = row.findViewById<TextView>(friendNameId) ?: return@Hook
                showInList(name, item.presence)
            },
        )
    }

    private fun patchProfiles() {
        patcher.patch(
            UserProfileHeaderView::class.java.getDeclaredMethod(
                "updateViewState",
                UserProfileHeaderViewModel.ViewState.Loaded::class.java,
            ),
            Hook { call ->
                val state = call.args[0] as UserProfileHeaderViewModel.ViewState.Loaded
                val header = call.thisObject as View
                val name = header.findViewById<View>(headerNameId)?.findViewById<TextView>(usernameTextId) ?: return@Hook
                val presence = if (state.showPresence && !state.user.isBot) state.presence else null
                // The name there has its size as a span, so its view doesn't know it.
                showNextTo(name, Devices.of(presence, consoles), ThemeUi.dp(name.context, 18))
            },
        )
    }

    private fun showInList(name: TextView, presence: Presence?) =
        showNextTo(name, Devices.of(presence, consoles), (name.textSize * 0.9f).toInt())

    private fun showNextTo(name: TextView, devices: Int, size: Int) {
        if (devices == 0 && !named.containsKey(name)) return
        val shown = name.compoundDrawablesRelative
        val end = shown[2]
        // Something else's icon stays.
        if (end != null && end !is DeviceRow) return
        if (end is DeviceRow && end.devices == devices && end.size == size) return
        val rightToLeft = name.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val row = if (devices == 0) null else DeviceRow(name.context, icons, devices, size, rightToLeft)
        // An icon another plugin put on the left itself isn't one of the relative ones, and would be lost.
        val start = shown[0] ?: if (rightToLeft) null else name.compoundDrawables[0]
        name.setCompoundDrawablesRelative(start, shown[1], row, shown[3])
        if (row == null) named.remove(name) else named[name] = true
    }

    // endregion

    private fun showOnDot(view: StatusView, presence: Presence?) {
        val shown = Devices.codeOf(presence?.status)
        val kind = if (!view.l || presence == null || shown == Devices.NONE || PresenceUtils.INSTANCE.getStreamingActivity(presence) != null) {
            -1
        } else {
            Devices.main(Devices.of(presence, consoles), shown)
        }
        if (kind < 0 || !setIcon(view, kind)) {
            // Rows are reused: a color left from someone else's icon would cover Discord's own dot.
            if (view.colorFilter != null) {
                view.colorFilter = null
                colored.remove(view)
            }
            return
        }
        view.colorFilter = StatusColors.filterOf(StatusColors.of(shown))
        colored[view] = true
        // Discord's background behind the icon: a circle for round icons, a rounded square like its phone's.
        view.m = kind == Devices.BROWSER || kind == Devices.XBOX
        view.invalidate()
    }

    private fun setIcon(view: StatusView, kind: Int): Boolean {
        val id = icons.resourceOf(kind)
        if (id != 0) {
            view.setImageResource(id)
        } else {
            view.setImageDrawable(icons.headset() ?: return false)
        }
        return true
    }

    /** Lists only fill a row again when its person changed, so the open ones are told to, here and behind settings. */
    private fun redrawLists() {
        Utils.mainThread.post {
            val channels = Utils.getResId("channels_list", "id")
            val friends = Utils.getResId("friends_list_recycler", "id")
            val chat = Utils.getResId("chat_list_recycler", "id")
            val members = Utils.getResId("widget_connected_list", "id")
            for (screen in OpenActivities.all()) {
                val root = screen.window?.peekDecorView() ?: continue
                root.findViewById<RecyclerView>(channels)?.adapter?.notifyDataSetChanged()
                root.findViewById<RecyclerView>(friends)?.adapter?.notifyDataSetChanged()
                if (isOptionOn(ringChat)) root.findViewById<RecyclerView>(chat)?.adapter?.notifyDataSetChanged()
                (root.findViewById<ViewGroup>(members)?.getChildAt(0) as? RecyclerView)?.adapter?.notifyDataSetChanged()
            }
        }
    }
}
