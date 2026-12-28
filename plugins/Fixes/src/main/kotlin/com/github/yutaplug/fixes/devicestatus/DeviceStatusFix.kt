package com.github.yutaplug.fixes.devicestatus

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.api.channel.ChannelUtils
import com.discord.models.presence.Presence
import com.discord.utilities.presence.PresenceUtils
import com.discord.views.StatusView
import com.discord.widgets.channels.list.WidgetChannelsListAdapter
import com.discord.widgets.channels.list.items.ChannelListItem
import com.discord.widgets.channels.list.items.ChannelListItemPrivate
import com.discord.widgets.channels.memberlist.adapter.ChannelMembersListAdapter
import com.discord.widgets.channels.memberlist.adapter.ChannelMembersListViewHolderMember
import com.discord.widgets.friends.FriendsListViewModel
import com.discord.widgets.friends.WidgetFriendsListAdapter
import com.discord.widgets.user.profile.UserProfileHeaderView
import com.discord.widgets.user.profile.UserProfileHeaderViewModel
import com.github.yutaplug.fixes.Fix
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
 * The color is a color filter, not a tint: Themes and Themer swap a tint's color (`ColorStateList.getColorForState`)
 * when a theme changes one of Discord's colors with the same value, which they don't do to Discord's own dots.
 */
internal class DeviceStatusFix :
    Fix(
        "BetterStatusIndicators",
        "Device status",
        "Shows the devices someone is on (phone, computer, browser, console or VR headset) in their status's color. " +
            "Its options pick where: on the status dot, or next to names.",
    ) {
    private val onDot = FixOption(
        "deviceStatusDot",
        "On the status dot",
        "The dot turns into their device. When off, dots look like they always do in Discord.",
        true,
    )
    private val inMembers = nameOption("deviceStatusMembers", "Next to names in the member list")
    private val inDms = nameOption("deviceStatusDms", "Next to names in DMs")
    private val inFriends = nameOption("deviceStatusFriends", "Next to names in the friends list")
    private val onProfiles = nameOption("deviceStatusProfiles", "Next to names on profiles")

    private fun nameOption(key: String, title: String) =
        FixOption(key, title, "Shows an icon for each device they're on.", false)

    override val fixOptions get() = listOf(onDot, inMembers, inDms, inFriends, onProfiles)

    private val memberNameId by lazy { Utils.getResId("channel_members_list_item_name", "id") }
    private val dmNameId by lazy { Utils.getResId("channels_list_item_private_name", "id") }
    private val friendNameId by lazy { Utils.getResId("friends_list_item_name", "id") }
    private val headerNameId by lazy { Utils.getResId("user_profile_header_primary_name", "id") }
    private val usernameTextId by lazy { Utils.getResId("username_text", "id") }

    private var icons = DeviceIcons(null)
    private val consoles by lazy { ConsoleStatuses(logger) }

    /** Dots this colored, to clear when the fix stops. Weak: views come and go with their screens. */
    private val colored = WeakHashMap<StatusView, Boolean>()

    /** Names this gave icons, the same way. */
    private val named = WeakHashMap<TextView, Boolean>()

    override fun start(context: Context) {
        icons = DeviceIcons(resources)
        consoles.start(patcher)
        if (isOptionOn(onDot)) {
            patcher.patch(
                StatusView::class.java.getDeclaredMethod("setPresence", Presence::class.java),
                Hook { call -> showOnDot(call.thisObject as StatusView, call.args[0] as Presence?) },
            )
        }
        if (isOptionOn(inMembers)) patchMembers()
        if (isOptionOn(inDms)) patchDms()
        if (isOptionOn(inFriends)) patchFriends()
        if (isOptionOn(onProfiles)) patchProfiles()
        redrawLists()
    }

    override fun stop(context: Context) {
        consoles.stop()
        // Their next setPresence redraws Discord's own icon, but nothing would take the color away again.
        for (view in ArrayList(colored.keys)) view.colorFilter = null
        colored.clear()
        for (name in ArrayList(named.keys)) showNextTo(name, 0, 0)
        named.clear()
        redrawLists()
    }

    // region Next to names

    private fun patchMembers() {
        patcher.patch(
            ChannelMembersListViewHolderMember::class.java.getDeclaredMethod(
                "bind",
                ChannelMembersListAdapter.Item.Member::class.java,
                Function0::class.java,
            ),
            Hook { call ->
                val item = call.args[0] as ChannelMembersListAdapter.Item.Member
                val row = (call.thisObject as ChannelMembersListViewHolderMember).itemView
                val name = row.findViewById<View>(memberNameId)?.findViewById<TextView>(usernameTextId) ?: return@Hook
                showInList(name, if (item.isBot) null else item.presence)
            },
        )
    }

    private fun patchDms() {
        patcher.patch(
            WidgetChannelsListAdapter.ItemChannelPrivate::class.java.getDeclaredMethod(
                "onConfigure",
                Integer.TYPE,
                ChannelListItem::class.java,
            ),
            Hook { call ->
                val item = call.args[1] as? ChannelListItemPrivate ?: return@Hook
                val row = (call.thisObject as WidgetChannelsListAdapter.ItemChannelPrivate).itemView
                val name = row.findViewById<TextView>(dmNameId) ?: return@Hook
                // A group has no presence.
                val presence = item.presence
                showInList(name, if (presence == null || ChannelUtils.a(item.channel)?.isBot == true) null else presence)
            },
        )
    }

    private fun patchFriends() {
        patcher.patch(
            WidgetFriendsListAdapter.ItemUser::class.java.getDeclaredMethod(
                "onConfigure",
                Integer.TYPE,
                FriendsListViewModel.Item::class.java,
            ),
            Hook { call ->
                val item = call.args[1] as? FriendsListViewModel.Item.Friend ?: return@Hook
                val row = (call.thisObject as WidgetFriendsListAdapter.ItemUser).itemView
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
        view.colorFilter = DeviceIcons.colorOf(shown)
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
            val members = Utils.getResId("widget_connected_list", "id")
            for (screen in OpenActivities.all()) {
                val root = screen.window?.peekDecorView() ?: continue
                root.findViewById<RecyclerView>(channels)?.adapter?.notifyDataSetChanged()
                root.findViewById<RecyclerView>(friends)?.adapter?.notifyDataSetChanged()
                (root.findViewById<ViewGroup>(members)?.getChildAt(0) as? RecyclerView)?.adapter?.notifyDataSetChanged()
            }
        }
    }
}
