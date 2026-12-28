package com.github.yutaplug.fixes.profilestyles

import android.content.Context
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import android.text.Spannable
import android.text.style.ForegroundColorSpan
import com.discord.api.channel.Channel
import com.discord.api.user.User
import com.discord.databinding.WidgetHomeBinding
import com.discord.models.member.GuildMember
import com.discord.utilities.spans.TypefaceSpanCompat
import com.discord.widgets.friends.FriendsListViewModel
import com.discord.widgets.friends.WidgetFriendsListAdapter
import com.discord.widgets.home.WidgetHome
import com.discord.widgets.home.WidgetHomeHeaderManager
import com.discord.widgets.home.WidgetHomeModel
import com.discord.stores.StoreStream
import com.discord.widgets.channels.list.WidgetChannelsListAdapter
import com.discord.widgets.channels.list.items.ChannelListItem
import com.discord.widgets.channels.list.items.ChannelListItemPrivate
import com.discord.widgets.channels.memberlist.adapter.ChannelMembersListAdapter
import com.discord.widgets.channels.memberlist.adapter.ChannelMembersListViewHolderMember
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemMessage
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemSystemMessage
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.discord.widgets.chat.list.entries.MessageEntry
import com.discord.widgets.user.profile.UserProfileHeaderView
import com.discord.widgets.user.profile.UserProfileHeaderViewModel
import com.discord.widgets.user.usersheet.WidgetUserSheet
import com.discord.widgets.user.usersheet.WidgetUserSheetViewModel
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.compactmessages.CompactRow
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.ProfileResponses
import com.github.yutaplug.fixes.readablenames.ReadableNamesFix
import com.github.yutaplug.fixes.rolecolors.LocalRoleStyle
import com.github.yutaplug.fixes.systemnames.SystemMessageNames

/**
 * Newer Discord's profile looks:
 * - display name styles (a font, and colors with an effect) on names in chat, the member list, DMs and profiles;
 * - role gradients, on the names of members whose color role has two or three colors;
 * - profile colors, the profile's two colors behind the profile screen;
 * - profile frames around it, and profile effects (animations) over it.
 *
 * Names are styled after Discord fills each row ([NamePainter]); the profile's looks come from the profile response
 * ([ProfileLooks], through [ProfileResponses]) and are drawn on the user sheet ([SheetLooks]).
 */
internal class ProfileStylesFix :
    Fix(
        "ProfileEffects",
        "Profile effects",
        "Display name fonts and effects, role gradients, profile colors, profile frames and animated profile " +
            "effects, like newer Discord.",
    ) {
    val nameStyles = FixOption(
        "profileNameStyles",
        "Display name styles",
        "Names in the font, colors and effect each person picked (gradient, neon, toon, pop) on profiles, the open " +
            "DM's name and group member lists. In servers, only the font, in the role's color; in DM messages, the " +
            "DM list and the friends list, only the font. Fonts download the first time they're needed.",
        true,
    )
    val systemNames = FixOption(
        "profileSystemNames",
        "Name fonts in system messages",
        "Names in messages like \"... joined the party\" show in their person's font too. Needs Display name styles.",
        true,
    )
    val roleGradients = FixOption(
        "profileRoleGradients",
        "Role gradients",
        "Names in their role's gradient, in servers that give a role two or three colors. Takes effect after " +
            "Discord reconnects.",
        true,
    )
    val profileColors = FixOption("profileThemeColors", "Profile colors", "A profile's two colors behind it.", true)
    val profileFrames = FixOption("profileFrames", "Profile frames", "The frame around a profile.", true)
    val profileEffects = FixOption(
        "profileAnimations",
        "Profile effects",
        "The animated effect over a profile.",
        true,
    )

    val fullNames = FixOption(
        "profileFullNames",
        "Full names in chat",
        "A name above a message that's too long for its line is drawn a little smaller so it fits, next to its tags " +
            "and time, instead of being cut off with \"...\". Styled fonts are often wider, so they get cut off sooner.",
        false,
    )

    override val fixOptions
        get() = listOf(nameStyles, systemNames, roleGradients, profileColors, profileFrames, profileEffects, fullNames)

    private val sheets = SheetLooks(this)
    private val onProfile = ProfileResponses.Listener { _, text -> ProfileLooks.take(text) }

    private val chatNameId by lazy { Utils.getResId("chat_list_adapter_item_text_name", "id") }
    private val memberNameId by lazy { Utils.getResId("channel_members_list_item_name", "id") }
    private val dmNameId by lazy { Utils.getResId("channels_list_item_private_name", "id") }
    private val friendNameId by lazy { Utils.getResId("friends_list_item_name", "id") }
    private val headerNameId by lazy { Utils.getResId("user_profile_header_primary_name", "id") }
    private val usernameTextId by lazy { Utils.getResId("username_text", "id") }

    /** Whether names get display name styles / role gradients: set while the fix runs. */
    private var namesOn = false
    private var rolesOn = false

    override fun start(context: Context) {
        val names = isOptionOn(nameStyles)
        val roles = isOptionOn(roleGradients)
        namesOn = names
        rolesOn = roles
        if (roles) RoleGradients.start(patcher, logger)
        // Discord's users get their style even with Aliucord's Decorations plugin off.
        if (names) StyleCopies.start(patcher, logger)
        if (names || roles) {
            patchNames(names, roles)
            running = this
        }
        if (names && isOptionOn(systemNames)) patchSystemNames()
        patchFullNames(isOptionOn(fullNames))
        val looks = isOptionOn(profileColors) || isOptionOn(profileFrames) || isOptionOn(profileEffects)
        // Profiles carry their person's name style too ([NameLooks.takeProfile]), for when Discord's users don't.
        if (names || looks) ProfileResponses.listen(patcher.api, onProfile)
        if (looks) patchProfiles()
    }

    override fun stop(context: Context) {
        if (running === this) running = null
        namesOn = false
        rolesOn = false
        ProfileResponses.forget(onProfile)
        sheets.stop()
        RoleGradients.stop()
        StyleCopies.stop()
        ProfileLooks.clear()
        CollectibleItems.clear()
        NameLooks.clear()
        StyleFonts.clear()
    }

    /** The person's own style, from the user object Discord gave the row or else the user store. */
    private fun styleOf(user: Any?, userId: Long): NameLook? =
        if (namesOn) NameLooks.ofUser(user) ?: NameLooks.ofUserId(userId) else null

    /**
     * A name in a server: only the font of the person's style, in their role's color (its gradient if it has
     * one, else Discord's own role color), like newer Discord. Elsewhere, the whole style.
     */
    private fun lookOf(user: Any?, userId: Long, guildId: Long, roleIds: () -> List<Long>?): NameLook? {
        val style = (if (namesOn) NameLooks.ofMember(userId, guildId) else null) ?: styleOf(user, userId)
        if (guildId == 0L) return style
        // The local style of Enhanced role colors is drawn here too, also with the Role gradients option off.
        val gradient = if (rolesOn || LocalRoleStyle.active) NameLooks.ofRoles(guildId, roleIds()) else null
        val font = style?.fontId ?: 0
        return when {
            gradient != null -> if (font != 0) NameLook(font, NameLook.ROLE, gradient.colors) else gradient
            font != 0 -> style?.fontOnly()
            else -> null
        }
    }

    /** The look of a name in chat. In DMs and groups, only the style's font: its colors would stand out on every message. */
    private fun messageLook(user: User?, member: GuildMember?): NameLook? {
        val guildId = member?.guildId ?: 0L
        val look = lookOf(user, user?.id ?: 0L, guildId) { member?.roles }
        return if (guildId == 0L) look?.fontOnly() else look
    }

    /** The line above a reply (who it's to) or an app's answer to a command (who used it), like the message's own name. */
    private fun paintReply(row: View, entry: MessageEntry, list: RecyclerView?) {
        val isCommand = entry.message.isInteraction
        val replied = entry.replyData?.messageEntry
        if (!isCommand && replied == null) return
        val name = row.findViewById<TextView>(ReplyIndent.nameId) ?: return
        // Hidden when the line shows no name: the message is deleted, not loaded or from someone blocked.
        if (name.visibility != View.VISIBLE) return
        val look = if (isCommand) {
            messageLook(entry.message.interaction?.c(), entry.interactionAuthor)
        } else {
            messageLook(replied?.message?.author, replied?.author)
        }
        NamePainter.paint(name, ReadableNamesFix.fit(look, list))
        if (look != null && look.fontId != 0) ReplyIndent.fit(name)
    }

    private fun patchNames(names: Boolean, roles: Boolean) {
        // Chat: the author's name above a message, and the name in the line above a reply.
        patcher.patch(
            WidgetChatListAdapterItemMessage::class.java.getDeclaredMethod("onConfigure", Integer.TYPE, ChatListEntry::class.java),
            Hook { call ->
                val entry = call.args[1] as? MessageEntry ?: return@Hook
                val item = call.thisObject as WidgetChatListAdapterItemMessage
                val row = item.itemView
                val name = row.findViewById<TextView>(chatNameId) ?: return@Hook
                val list = item.adapter.recycler
                NamePainter.paint(name, ReadableNamesFix.fit(messageLook(entry.message.author, entry.author), list))
                paintReply(row, entry, list)
            },
        )

        // The member list.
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
                val guildId = item.guildId ?: 0L
                val userId = item.userId
                val look = lookOf(null, userId, guildId) { NameLooks.rolesOf(guildId, userId) }
                NamePainter.paint(name, ReadableNamesFix.fitMember(look, row))
            },
        )

        if (!names) return

        // DMs: a direct message's name (not a group's). Its colors only show while it's the open DM, like newer
        // Discord; otherwise only its font.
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
                val look = dmRecipientLook(item.channel)
                NamePainter.paint(name, if (item.selected) look else look?.fontOnly())
            },
        )

        // The open DM's name in the chat's title bar.
        patcher.patch(
            WidgetHomeHeaderManager::class.java.getDeclaredMethod(
                "configure",
                WidgetHome::class.java,
                WidgetHomeModel::class.java,
                WidgetHomeBinding::class.java,
            ),
            Hook { call ->
                val home = call.args[0] as WidgetHome
                val title = home.actionBarTitleLayout?.title ?: return@Hook
                val channel = (call.args[1] as WidgetHomeModel).channel
                NamePainter.paint(title, channel?.let { dmRecipientLook(it) })
            },
        )

        // The friends list, and pending friend requests: only the style's font, like the DM list's unopened DMs.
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
                NamePainter.paint(name, styleOf(item.user, item.user.id)?.fontOnly())
            },
        )
        patcher.patch(
            WidgetFriendsListAdapter.ItemPendingUser::class.java.getDeclaredMethod(
                "onConfigure",
                Integer.TYPE,
                FriendsListViewModel.Item::class.java,
            ),
            Hook { call ->
                val item = call.args[1] as? FriendsListViewModel.Item.PendingFriendRequest ?: return@Hook
                val row = (call.thisObject as WidgetFriendsListAdapter.ItemPendingUser).itemView
                val name = row.findViewById<TextView>(friendNameId) ?: return@Hook
                NamePainter.paint(name, styleOf(item.user, item.user.id)?.fontOnly())
            },
        )

        // Profiles: the name under the avatar. Profiles don't show role colors, so only the person's own style.
        patcher.patch(
            UserProfileHeaderView::class.java.getDeclaredMethod(
                "updateViewState",
                UserProfileHeaderViewModel.ViewState.Loaded::class.java,
            ),
            Hook { call ->
                val state = call.args[0] as UserProfileHeaderViewModel.ViewState.Loaded
                val header = call.thisObject as View
                val name = header.findViewById<View>(headerNameId)?.findViewById<TextView>(usernameTextId) ?: return@Hook
                val user = state.user
                val look = NameLooks.ofMember(user.id, state.guildMember?.guildId ?: 0L)
                    ?: NameLooks.ofUserId(user.id) ?: NameLooks.ofUser(user)
                if (look != null) dropNameSpans(name, look)
                NamePainter.paint(name, look)
                makeRoomForGlow(name, header, look?.effect == NameLook.NEON && look.colors.isNotEmpty())
            },
        )
    }

    /**
     * Lets a neon name glow past its view, which otherwise cuts the glow off in a visible box. A text view only draws
     * past its sides as far as its own shadow reaches, so it gets one that can't be seen.
     */
    private fun makeRoomForGlow(name: TextView, header: View, glows: Boolean) {
        if (!glows) {
            if (name.shadowRadius != 0f) name.setShadowLayer(0f, 0f, 0f, 0)
            return
        }
        name.setShadowLayer(NamePainter.glowRadius(name.resources.displayMetrics.density, name.textSize) * 2, 0f, 0f, 0)
        var parent = name.parent
        while (parent is ViewGroup) {
            parent.clipChildren = false
            parent.clipToPadding = false
            if (parent === header) break
            parent = parent.parent
        }
    }

    /** Names in system messages: only the font, in the color Discord gave them, like newer Discord. */
    private fun patchSystemNames() {
        patcher.patch(
            WidgetChatListAdapterItemSystemMessage::class.java.getDeclaredMethod("onConfigure", Integer.TYPE, ChatListEntry::class.java),
            Hook { call ->
                val message = (call.args[1] as? MessageEntry ?: return@Hook).message
                val view = WidgetChatListAdapterItemSystemMessage
                    .`access$getBinding$p`(call.thisObject as WidgetChatListAdapterItemSystemMessage).h
                val parts = SystemMessageNames.find(message, view.text, view.context).mapNotNull { name ->
                    styleOf(name.user, name.user.id)?.fontOnly()?.let { NamePart(name.start, name.end, it) }
                }
                NamePainter.paintParts(view, parts)
            },
        )
    }

    /**
     * Chat names shrink to fit their line instead of ending in "..." when [full] ([NameFit]). Also hooked when it's
     * off, to give names shrunk before it was turned off their size back (chat rows are reused); rows that were
     * never fitted are left alone.
     */
    private fun patchFullNames(full: Boolean) {
        patcher.patch(
            WidgetChatListAdapterItemMessage::class.java.getDeclaredMethod("onConfigure", Integer.TYPE, ChatListEntry::class.java),
            Hook { call ->
                if (call.args[1] !is MessageEntry) return@Hook
                val name = (call.thisObject as WidgetChatListAdapterItemMessage).itemView
                    .findViewById<TextView>(chatNameId) ?: return@Hook
                // A compact row is only as wide as its name, and gives a long one its own line.
                NameFit.apply(name, full && CompactRow.of((call.thisObject as WidgetChatListAdapterItemMessage).itemView) == null)
            },
        )
    }

    /** The style of a direct message's other person; null for groups and server channels. */
    private fun dmRecipientLook(channel: Channel): NameLook? {
        if (channel.D() != Channel.DM) return null
        val recipient = channel.z()?.firstOrNull() ?: return null
        return NameLooks.ofUserId(recipient.id) ?: NameLooks.ofUser(recipient)
    }

    /**
     * The profile's name is text with Discord's font and color as spans over it (`getSpannableForUserNameWithDiscrim`),
     * which win over the view's own typeface and color. Discord builds that text again on every update, so its spans
     * only need taking out, not putting back.
     */
    private fun dropNameSpans(name: TextView, look: NameLook) {
        val text = name.text as? Spannable ?: return
        if (look.fontId != 0) {
            for (span in text.getSpans(0, text.length, TypefaceSpanCompat::class.java)) text.removeSpan(span)
        }
        if (look.colors.isNotEmpty()) {
            for (span in text.getSpans(0, text.length, ForegroundColorSpan::class.java)) text.removeSpan(span)
        }
    }

    companion object {
        /** The running fix, while it styles names; holds no views. */
        @Volatile private var running: ProfileStylesFix? = null

        /**
         * Styles a name Fixes draws itself (e.g. the reactions sheet) like the names Discord draws: [user] is a model or
         * API user (or null to look them up), [guildId] 0 outside servers. Main thread only. Does nothing while the fix
         * is off.
         */
        fun paintName(view: TextView, user: Any?, userId: Long, guildId: Long) {
            val fix = running ?: return
            NamePainter.paint(view, fix.lookOf(user, userId, guildId) { NameLooks.rolesOf(guildId, userId) })
        }
    }

    private fun patchProfiles() {
        sheets.start()
        patcher.patch(
            WidgetUserSheet::class.java.getDeclaredMethod("onViewCreated", View::class.java, Bundle::class.java),
            Hook { call ->
                try {
                    sheets.attach(call.args[0] as View, (call.thisObject as WidgetUserSheet).arguments)
                } catch (e: Throwable) {
                    logger.error("Couldn't add profile looks", e)
                }
            },
        )
        // Each update of the sheet can show sections that weren't there yet (activity, server, admin actions).
        if (isOptionOn(profileColors)) {
            patcher.patch(
                WidgetUserSheet::class.java.getDeclaredMethod(
                    "configureUI",
                    WidgetUserSheetViewModel.ViewState::class.java,
                ),
                Hook { call ->
                    val root = (call.thisObject as WidgetUserSheet).view as? ViewGroup ?: return@Hook
                    sheets.paintSections(root.getChildAt(0) ?: return@Hook)
                },
            )
        }
        // Discord sets the banner's color again once the profile has loaded.
        patcher.patch(
            UserProfileHeaderView::class.java.getDeclaredMethod(
                "updateBannerColor",
                UserProfileHeaderViewModel.ViewState.Loaded::class.java,
            ),
            Hook { call -> sheets.paintHeader(call.thisObject as View) },
        )
    }
}
