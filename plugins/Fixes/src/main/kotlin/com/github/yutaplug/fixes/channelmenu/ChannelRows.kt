package com.github.yutaplug.fixes.channelmenu

import android.view.View
import android.widget.LinearLayout
import com.aliucord.Utils
import com.discord.app.AppBottomSheet
import com.discord.widgets.channels.list.WidgetChannelsListItemChannelActions
import com.github.yutaplug.fixes.messagemenu.CardPlaces
import com.github.yutaplug.fixes.messagemenu.MenuRows
import java.lang.reflect.Method

/** The rows of the menu from holding a channel, a category or a DM. */
internal object ChannelRows : MenuRows("channelMenu", "ModernChannelMenu") {
    // Discord's rows, by their view ids.
    const val PROFILE = "dm_action_profile"
    const val MARK_READ = "text_action_mark_as_read"
    const val MUTE = "text_action_mute"
    const val THREADS = "text_action_thread_browser"
    const val EDIT = "action_channel_settings"
    const val NOTIFICATIONS = "action_channel_notifications"
    const val INVITE = "action_invite"
    const val COPY_ID = "action_copy_id"

    // Fixes' own.
    const val FAVORITE = "text:Favorite Channel"
    const val PIN = "text:Pin Channel"
    const val PIN_DM = "text:Pin DM"
    const val CLOSE_DM = "text:Close DM"
    const val CLONE = "text:Clone Channel"
    const val COPY_LINK = "text:Copy Link"
    const val PERMISSIONS_LABEL = "View Permissions"
    const val PERMISSIONS = "text:$PERMISSIONS_LABEL"

    /** The option of Show permissions that adds its row. */
    const val PERMISSIONS_OPTION = "showPermsInMenus"
    const val FOLLOW = "text:Unfollow Channel Category"

    /** An announcement channel's, which sends its posts to a server of yours. */
    const val FOLLOW_NEWS = "text:Follow"

    /** The line above Copy ID. */
    const val DIVIDER = "developer_divider"

    /** Mute or Unmute, and Edit Channel or Category. */
    override val changingTexts = setOf(MUTE, EDIT)

    override val sameRow = mapOf(
        "Unfavorite Channel" to "Favorite Channel",
        "Favorite DM" to "Favorite Channel",
        "Unfavorite DM" to "Favorite Channel",
        "Unpin Channel" to "Pin Channel",
        "Unpin DM" to "Pin DM",
        "Leave Group" to "Close DM",
        "Add to Channel List" to "Unfollow Channel Category",
        "Remove from Channel List" to "Unfollow Channel Category",
        "Unmute Yourself" to "Mute Yourself",
    )

    override val rows = listOf(
        Row(PROFILE, "profile", "ic_profile_24dp"),
        Row(MARK_READ, "mark_as_read", "ic_visibility_white_24dp"),
        added("Pin DM", "ic_pin_24dp", "DMPins"),
        added("Pin Channel", "ic_pin_24dp", "FavoriteChannels", "favoritesShowPins", false),
        added("Favorite Channel", "ic_star_24dp", "FavoriteChannels"),
        added("Unfollow Channel Category", "ic_close_24dp", "Onboarding"),
        Row(MUTE, "mute_channel_generic", "ic_notifications_white_a60_24dp"),
        added("Mute Yourself", "ic_lock_dark_a60_24dp", "LocalMute"),
        added("Close DM", "ic_close_24dp", "CloseDMs"),
        Row(THREADS, "threads", "ic_thread_white_24dp"),
        Row(EDIT, "edit_channel", "ic_settings_white_a60_24dp"),
        added("Clone Channel", "ic_copy_24dp", "CloneChannels"),
        added(PERMISSIONS_LABEL, "ic_shieldstar_24dp", "ShowPerms", PERMISSIONS_OPTION),
        Row(NOTIFICATIONS, "notification_settings", "ic_notifications_settings_white_a60_24dp"),
        Row(INVITE, "instant_invite", "ic_person_add_white_a60_24dp"),
        added("Follow", "ic_channel_announcements", "FollowAnnouncements"),
        added("Copy Link", "ic_link_white_24dp", "CopyLinks"),
        Row(COPY_ID, "copy_id", "ic_content_copy_white_a60_24dp"),
    )

    override val cards = CardPlaces(
        listOf(
            listOf(FAVORITE),
            listOf(PROFILE, INVITE, PIN, PIN_DM, FOLLOW, FOLLOW_NEWS, COPY_LINK),
            listOf(MARK_READ, MUTE, "text:Mute Yourself", NOTIFICATIONS),
            listOf(THREADS),
            listOf(EDIT, CLONE, PERMISSIONS),
            listOf(CLOSE_DM),
            listOf(COPY_ID),
        ),
        // Other plugins' rows, with Edit Channel.
        others = 4,
    )

    /** Sets the menu's rows up, whenever the channel changes. */
    val setUp: Method = WidgetChannelsListItemChannelActions::class.java
        .getDeclaredMethod("configureUI", WidgetChannelsListItemChannelActions.Model::class.java)

    private val muteId by lazy { Utils.getResId(MUTE, "id") }
    private val titleId by lazy { Utils.getResId("channels_list_item_text_actions_title", "id") }

    override fun listOf(sheet: AppBottomSheet): LinearLayout? = sheet.view?.findViewById<View>(muteId)?.parent as? LinearLayout

    override fun isTop(view: View): Boolean = isHeader(view, titleId)

    override fun isDanger(key: String) = key == CLOSE_DM
}
