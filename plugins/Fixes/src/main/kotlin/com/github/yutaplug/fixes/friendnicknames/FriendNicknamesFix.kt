package com.github.yutaplug.fixes.friendnicknames

import android.content.Context
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aliucord.Http
import com.aliucord.Utils
import com.aliucord.api.GatewayAPI
import com.aliucord.fragments.InputDialog
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.aliucord.utils.SerializedName
import com.discord.api.channel.Channel
import com.discord.api.channel.ChannelUtils
import com.discord.models.member.GuildMember
import com.discord.models.message.Message
import com.discord.utilities.message.MessageUtils
import com.discord.stores.StoreStream
import com.discord.widgets.channels.list.WidgetChannelsListAdapter
import com.discord.widgets.channels.list.items.ChannelListItem
import com.discord.widgets.channels.list.items.ChannelListItemPrivate
import com.discord.widgets.channels.memberlist.adapter.ChannelMembersListAdapter
import com.discord.widgets.channels.memberlist.adapter.ChannelMembersListViewHolderMember
import com.discord.widgets.friends.FriendsListViewModel
import com.discord.widgets.friends.WidgetFriendsListAdapter
import com.github.yutaplug.fixes.Fix
import org.json.JSONArray
import org.json.JSONObject
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap
import b.a.a.d.a as UserActionsDialog
import com.discord.models.user.User as ModelUser

/**
 * Friend nicknames, like newer Discord: a name only you see for a friend, saved to your account (the relationship's
 * `nickname`), so it matches the official apps. It's shown instead of their name in DMs, group DMs, their member lists,
 * the DM list and the friends list (servers keep showing server nicknames and names), and set from "Edit Friend Nickname" in the
 * ⋮ menu of a friend's profile.
 */
internal class FriendNicknamesFix :
    Fix(
        "NativeFriendNicknames",
        "Friend nicknames",
        "Give friends a nickname only you see, from the ⋮ menu on their profile. It's shown in DMs and the friends " +
            "list, and saved to your account like on newer Discord.",
    ) {
    override val alsoReplaces get() = listOf("FriendNicknames")

    /** Friends' nicknames by user id (only friends with one). */
    private val nicknames = ConcurrentHashMap<Long, String>()

    /** Friends, with or without a nickname. */
    private val friends = ConcurrentHashMap.newKeySet<Long>()

    private val rowId = View.generateViewId()

    @Volatile private var running = false

    class Relationship(
        @SerializedName("id") val id: Long = 0,
        @SerializedName("type") val type: Int = 0,
        @SerializedName("nickname") val nickname: String? = null,
    )

    class Ready(@SerializedName("relationships") val relationships: List<Relationship>? = null)

    override fun start(context: Context) {
        running = true
        // The last known nicknames, right away: Discord draws the DM list from its cache before READY arrives,
        // and names are only worked out when a row is drawn.
        readCache()
        listen()
        load()
        patchNames()
        patchMenu()
    }

    // region cache

    private fun readCache() {
        try {
            val saved = JSONObject(settings.getString(CACHE_KEY, "{}"))
            val ids = saved.keys()
            while (ids.hasNext()) {
                val id = ids.next()
                val userId = id.toLongOrNull() ?: continue
                friends.add(userId)
                saved.optString(id).takeIf { it.isNotEmpty() }?.let { nicknames[userId] = it }
            }
        } catch (e: Throwable) {
            logger.error("Couldn't read the saved friend nicknames", e)
        }
    }

    /** After the nicknames changed: saved for the next start, and what's on screen is drawn again with them. */
    private fun changed() {
        val json = JSONObject()
        for ((id, nickname) in nicknames) json.put(id.toString(), nickname)
        settings.setString(CACHE_KEY, json.toString())
        Utils.mainThread.post { redraw() }
    }

    /** Draws every list on the screen in front again (DM list, chat, friends list), so names are worked out anew. */
    private fun redraw() {
        val root = com.github.yutaplug.fixes.OpenActivities.front()?.window?.peekDecorView() ?: return
        fun visit(view: View) {
            if (view is androidx.recyclerview.widget.RecyclerView) view.adapter?.notifyDataSetChanged()
            if (view is ViewGroup) {
                var i = 0
                while (i < view.childCount) visit(view.getChildAt(i++))
            }
        }
        visit(root)
    }

    /** Runs [update] on the nicknames, then [changed] if they're different afterwards. */
    private fun updating(update: () -> Unit) {
        // The gateway's thread and the startup load can both change them.
        val differs = synchronized(nicknames) {
            val before = HashMap(nicknames)
            update()
            before != HashMap(nicknames)
        }
        if (differs) changed()
    }

    // endregion

    override fun stop(context: Context) {
        running = false
        unlisten()
        nicknames.clear()
        friends.clear()
    }

    fun nicknameOf(userId: Long): String? = if (running) nicknames[userId] else null

    // region data

    private fun listen() {
        GatewayAPI.onEvent("READY", Ready::class.java) { ready ->
            val list = ready.relationships
            // Kept as they were if READY's list couldn't be read.
            if (!running || list == null) return@onEvent
            updating {
                nicknames.clear()
                friends.clear()
                list.forEach { remember(it.id, it.type, it.nickname) }
            }
        }
        GatewayAPI.onEvent("RELATIONSHIP_ADD", Relationship::class.java) { if (running) updating { remember(it.id, it.type, it.nickname) } }
        GatewayAPI.onEvent("RELATIONSHIP_UPDATE", Relationship::class.java) { if (running) updating { remember(it.id, it.type, it.nickname) } }
        GatewayAPI.onEvent("RELATIONSHIP_REMOVE", Relationship::class.java) {
            if (!running) return@onEvent
            updating {
                friends.remove(it.id)
                nicknames.remove(it.id)
            }
        }
    }

    private fun unlisten() {
        try {
            val list = GatewayAPI::class.java.getMethod("getRegisteredEventListeners").invoke(GatewayAPI) as MutableList<*>
            val getType = Class.forName("com.aliucord.api.GatewayAPI\$RegisteredEventListener").getMethod("getType")
            val ours = setOf(Ready::class.java, Relationship::class.java)
            list.removeAll { it != null && getType.invoke(it) in ours }
        } catch (e: Throwable) {
            logger.error("Couldn't remove the gateway listeners", e)
        }
    }

    private fun remember(userId: Long, type: Int, nickname: String?) {
        if (type != FRIEND) {
            friends.remove(userId)
            nicknames.remove(userId)
            return
        }
        friends.add(userId)
        if (nickname == null || nickname.trim().isEmpty()) nicknames.remove(userId) else nicknames[userId] = nickname
    }

    /** READY came before the fix started (it's turned on while Discord runs), so the list is fetched once. */
    private fun load() {
        Utils.threadPool.execute {
            try {
                val list = JSONArray(request("/users/@me/relationships", "GET", null))
                if (!running) return@execute
                updating {
                    // The server's list replaces the saved one (nicknames removed elsewhere go too).
                    nicknames.clear()
                    friends.clear()
                    var i = 0
                    while (i < list.length()) {
                        val item = list.optJSONObject(i++) ?: continue
                        val id = item.optString("id").toLongOrNull() ?: continue
                        remember(id, item.optInt("type"), item.optString("nickname").takeIf { !item.isNull("nickname") })
                    }
                }
            } catch (e: Throwable) {
                logger.error("Couldn't load friend nicknames", e)
            }
        }
    }

    /** Sets or clears ([nickname] empty) a friend's nickname. Blocking; throws with Discord's message. */
    private fun save(userId: Long, nickname: String) {
        val value: Any = nickname.trim().takeIf { it.isNotEmpty() } ?: JSONObject.NULL
        request("/users/@me/relationships/$userId", "PATCH", JSONObject().put("nickname", value))
        updating { remember(userId, FRIEND, nickname.trim()) }
    }

    private fun request(path: String, method: String, body: JSONObject?): String {
        Http.Request.newDiscordRNRequest(path, method).use { request ->
            request.setRequestTimeout(15_000)
            val response = if (body != null) {
                request.setHeader("Content-Type", "application/json").executeWithBody(body.toString())
            } else {
                request.execute()
            }
            response.use {
                if (it.ok()) return if (it.statusCode == 204) "" else it.text()
                val error = try {
                    request.conn.errorStream?.bufferedReader()?.use { reader -> reader.readText() }
                } catch (_: Throwable) {
                    null
                }
                val message = try {
                    JSONObject(error ?: "").optString("message").takeIf { text -> text.isNotEmpty() }
                } catch (_: Throwable) {
                    null
                }
                throw IllegalStateException(message ?: "HTTP ${it.statusCode}")
            }
        }
    }

    // endregion

    // region showing

    private fun patchNames() {
        // 126.21's one place for "the name to show for this user here" (messages, the DM list and top bar, ...).
        // Outside servers (no server member, no server channel) a friend's nickname wins.
        patcher.patch(
            GuildMember.Companion::class.java.getDeclaredMethod(
                "getNickOrUsername",
                ModelUser::class.java,
                GuildMember::class.java,
                Channel::class.java,
                List::class.java,
            ),
            Hook { call ->
                if (call.args[1] != null) return@Hook
                val channel = call.args[2] as Channel?
                if (channel != null && channel.i() != 0L) return@Hook
                nicknameOf((call.args[0] as ModelUser).id)?.let { call.result = it }
            },
        )
        // A DM's or unnamed group DM's name, made from its members' names one at a time by this lambda.
        patcher.patch(
            recipientName,
            Hook { call ->
                val user = call.args[0] as? com.discord.api.user.User ?: return@Hook
                nicknameOf(user.id)?.let { call.result = it }
            },
        )
        // That lambda is too small to rely on: ART can compile it into its caller, and then its hook only runs some
        // of the time (DM names showed nicknames after some restarts and not others). So the name it's part of is
        // also made again here (the DM list, the chat's title bar)...
        patcher.patch(
            ChannelUtils::class.java.getDeclaredMethod("c", Channel::class.java),
            Hook { call -> privateName(call.args[0] as Channel)?.let { call.result = it } },
        )
        // `c` is small too, and was compiled into its callers on some phones: nicknames then showed only right after
        // clearing the app's cache (which drops the compiled code) and were gone again after a restart. So the
        // names are also set in larger methods that can't be compiled into their callers. This one turns a channel
        // into its title (the chat's title bar, "Message @..." in the chat box, notifications, ...).
        patcher.patch(
            ChannelUtils::class.java.getDeclaredMethod("d", Channel::class.java, Context::class.java, java.lang.Boolean.TYPE),
            Hook { call ->
                val channel = call.args[0] as Channel
                val name = privateName(channel) ?: return@Hook
                // With its prefix, a DM's title is "@name", as Discord writes it.
                call.result = if (call.args[2] as Boolean && channel.D() == DM) "@$name" else name
            },
        )
        // Messages' author and mention names, once per message as the chat list is built.
        patcher.patch(
            MessageUtils::class.java.getDeclaredMethod(
                "getNickOrUsernames",
                Message::class.java,
                Channel::class.java,
                Map::class.java,
                List::class.java,
            ),
            Hook { call ->
                if (!running || nicknames.isEmpty()) return@Hook
                // Servers keep server nicknames and names.
                val channel = call.args[1] as Channel?
                if (channel != null && channel.i() != 0L) return@Hook
                @Suppress("UNCHECKED_CAST")
                val names = call.result as? MutableMap<Long, String> ?: return@Hook
                for (id in names.keys.toList()) nicknames[id]?.let { names[id] = it }
            },
        )
        // ...and set on the DM list's rows, in case that one's compiled into the row too.
        patcher.patch(
            WidgetChannelsListAdapter.ItemChannelPrivate::class.java.getDeclaredMethod(
                "onConfigure",
                Integer.TYPE,
                ChannelListItem::class.java,
            ),
            Hook { call ->
                val item = call.args[1] as? ChannelListItemPrivate ?: return@Hook
                val name = privateName(item.channel) ?: return@Hook
                val view = (call.thisObject as WidgetChannelsListAdapter.ItemChannelPrivate).itemView
                    .findViewById<TextView>(Utils.getResId("channels_list_item_private_name", "id")) ?: return@Hook
                if (view.text?.toString() != name) view.text = name
            },
        )
        // The friends list shows usernames directly.
        patcher.patch(
            WidgetFriendsListAdapter.ItemUser::class.java.getDeclaredMethod("onConfigure", Integer.TYPE, FriendsListViewModel.Item::class.java),
            Hook { call ->
                val friend = call.args[1] as? FriendsListViewModel.Item.Friend ?: return@Hook
                val nickname = nicknameOf(friend.user.id) ?: return@Hook
                (call.thisObject as WidgetFriendsListAdapter.ItemUser).itemView
                    .findViewById<TextView>(Utils.getResId("friends_list_item_name", "id"))?.text = nickname
            },
        )
        // The member list of a DM or group DM (its members have no server). The row is given a copy with the nickname
        // before it's drawn, so Profile effects styles the nickname like any name.
        patcher.patch(
            ChannelMembersListViewHolderMember::class.java.getDeclaredMethod(
                "bind",
                ChannelMembersListAdapter.Item.Member::class.java,
                Function0::class.java,
            ),
            PreHook { call ->
                val member = call.args[0] as ChannelMembersListAdapter.Item.Member
                if (member.guildId != null) return@PreHook
                val nickname = nicknameOf(member.userId) ?: return@PreHook
                call.args[0] = ChannelMembersListAdapter.Item.Member(
                    member.userId, null, nickname, member.isBot, member.tagText, member.tagVerified, member.presence,
                    member.color, member.avatarUrl, member.showOwnerIndicator, member.premiumSince,
                    member.isApplicationStreaming, member.canDisplayStatusEmoji, member.userFlags,
                )
            },
        )
    }

    private val recipientName: Method by lazy {
        Class.forName("com.discord.api.channel.ChannelUtils\$getDisplayName\$1").getDeclaredMethod("invoke", Any::class.java)
    }
    private val recipientNamer: Any by lazy {
        Class.forName("com.discord.api.channel.ChannelUtils\$getDisplayName\$1").getField("INSTANCE").get(null)!!
    }

    /**
     * A DM's name with friend nicknames, or null when Discord's own stands: a DM is named after the other person,
     * a group DM without its own name after everyone in it (as Discord joins them). Null when nobody in it has one.
     */
    private fun privateName(channel: Channel): String? {
        if (!running || nicknames.isEmpty()) return null
        val type = channel.D()
        if (type != DM && type != GROUP_DM) return null
        if (type == GROUP_DM && !channel.p().isNullOrEmpty()) return null
        val people = channel.z() ?: return null
        if (people.isEmpty()) return null
        if (type == DM) return nicknameOf(people[0].id)
        var anyNickname = false
        for (person in people) if (nicknames.containsKey(person.id)) anyNickname = true
        if (!anyNickname) return null
        val names = StringBuilder()
        for (person in people) {
            if (names.isNotEmpty()) names.append(", ")
            // Through Discord's own lambda (called directly, so its hook runs): nickname or Discord's name.
            names.append(nicknameOf(person.id) ?: (recipientName.invoke(recipientNamer, person) as? String ?: person.username))
        }
        return names.toString()
    }

    // endregion

    // region editing

    /** "Edit Friend Nickname" in the ⋮ menu of a friend's profile. */
    private fun patchMenu() {
        patcher.patch(
            UserActionsDialog::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook { call ->
                val dialog = call.thisObject as UserActionsDialog
                val root = call.args[0] as View
                val userId = dialog.arguments?.getLong("com.discord.intent.extra.EXTRA_USER_ID", 0L) ?: 0L
                if (userId == 0L || userId !in friends) return@Hook
                val row = menuRow(root) ?: return@Hook
                row.setOnClickListener {
                    dialog.dismiss()
                    edit(dialog.parentFragmentManager, userId)
                }
            },
        )
    }

    /** A copy of the menu's Remove Friend row, above it, with Discord's edit icon for the theme. */
    private fun menuRow(root: View): TextView? {
        root.findViewById<TextView>(rowId)?.let { return it }
        val removeId = Utils.getResId("user_actions_dialog_remove_friend_item", "id")
        val anchor = root.findViewById<View>(removeId) ?: return null
        val container = anchor.parent as? ViewGroup ?: return null
        val template = LayoutInflater.from(root.context)
            .inflate(Utils.getResId("user_actions_dialog", "layout"), null) as ViewGroup
        val row = template.findViewById<TextView>(removeId) ?: return null
        (row.parent as ViewGroup).removeView(row)
        row.id = rowId
        row.text = "Edit Friend Nickname"
        row.visibility = View.VISIBLE
        val value = TypedValue()
        val icon = if (root.context.theme.resolveAttribute(Utils.getResId("ic_edit", "attr"), value, true) && value.resourceId != 0) {
            ContextCompat.getDrawable(root.context, value.resourceId)
        } else {
            null
        }
        row.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, null, null)
        container.addView(row, container.indexOfChild(anchor))
        return row
    }

    private fun edit(manager: androidx.fragment.app.FragmentManager, userId: Long) {
        val dialog = InputDialog()
            .setTitle("Edit Friend Nickname")
            .setDescription("Only you can see this. It's shown instead of their name in DMs and your friends list. Leave it empty to remove it.")
            .setPlaceholderText("Nickname")
        dialog.setOnDialogShownListener {
            dialog.inputLayout.editText?.apply {
                // Discord's limit.
                filters = arrayOf(android.text.InputFilter.LengthFilter(32))
                setText(nicknames[userId] ?: "")
                setSelection(text.length)
            }
        }
        dialog.setOnOkListener {
            val nickname = dialog.input.toString()
            dialog.dismiss()
            Utils.threadPool.execute {
                val error = try {
                    save(userId, nickname)
                    null
                } catch (e: Throwable) {
                    e.message ?: "unknown error"
                }
                Utils.mainThread.post {
                    if (error != null) {
                        Utils.showToast("Couldn't change the nickname: $error")
                    } else {
                        Utils.showToast(if (nickname.trim().isEmpty()) "Nickname removed" else "Nickname saved")
                    }
                }
            }
        }
        dialog.show(manager, "FixesFriendNickname")
    }

    // endregion

    private companion object {
        const val FRIEND = 1
        const val DM = 1
        const val GROUP_DM = 3

        /** The last known nicknames, by user id (JSON), for the next start. */
        const val CACHE_KEY = "friendNicknamesCache"
    }
}
