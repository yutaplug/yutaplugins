package com.github.yutaplug.fixes.channelmenu

import android.view.View
import android.widget.LinearLayout
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.discord.app.AppBottomSheet
import com.discord.widgets.channels.list.WidgetChannelsListItemThreadActions
import com.github.yutaplug.fixes.messagemenu.CardPlaces
import com.github.yutaplug.fixes.messagemenu.MenuRows
import java.lang.reflect.Method

/** The rows of the menu from holding a thread or a forum post. Its look is Modern channel menu's too. */
internal object ThreadRows : MenuRows("threadMenu", "ModernChannelMenu") {
    private const val ID = "channels_list_item_thread_actions_"

    // Discord's rows, by their view ids.
    const val MARK_READ = ID + "mark_as_read"
    const val MUTE = ID + "mute"
    const val NOTIFICATIONS = ID + "channel_notifications"
    const val EDIT = ID + "edit"

    /** The only one that isn't a text with an icon: an icon next to two texts. */
    const val ARCHIVE = ID + "archive_settings"
    const val UNARCHIVE = ID + "unarchive"
    const val LEAVE = ID + "leave"
    const val COPY_ID = ID + "copy_id"

    // Fixes' own.
    const val COPY_LINK = "text:Copy Link"
    const val TAGS = "text:Change Tags"
    const val LOCK = "text:Lock Thread"
    const val JOIN = "text:Join Thread"
    const val CLOSE = "text:Close Thread"
    const val PIN = "text:Pin Post"
    const val DELETE = "text:Delete Thread"

    /** Forum and media channels, whose threads are posts. */
    private val FORUMS = setOf(15, 16)

    /** The lines above Edit Thread and Copy ID. */
    val dividers = listOf(ID + "divider", ID + "developer_divider")

    /** Mute has the thread's name in it, and the others are called something else for a post (PostMenuFix). */
    override val changingTexts = setOf(MUTE, EDIT, UNARCHIVE, LEAVE)

    override val sameRow = mapOf(
        "Unlock Thread" to "Lock Thread",
        "Lock Post" to "Lock Thread",
        "Unlock Post" to "Lock Thread",
        "Follow Post" to "Join Thread",
        "Close Post" to "Close Thread",
        "Unpin Post" to "Pin Post",
        "Delete Post" to "Delete Thread",
        "Delete Message" to "Delete Thread",
    )

    override val rows = listOf(
        Row(MARK_READ, "mark_as_read", "ic_visibility_white_24dp"),
        Row(MUTE, "mute_thread", "ic_notifications_white_a60_24dp"),
        Row(NOTIFICATIONS, "notification_settings", "ic_notifications_settings_white_a60_24dp"),
        added("Join Thread", "ic_person_add_new_white_24dp", "PostMenu"),
        added("Copy Link", "ic_link_white_24dp", "CopyLinks"),
        Row(EDIT, "edit_thread", "ic_edit_white_a60_24dp"),
        added("Change Tags", "ic_edit_24dp", "ForumTagFix"),
        Row(ARCHIVE, "archive_settings", "ic_recent_white_a60_24dp"),
        Row(UNARCHIVE, "unarchive_thread", "ic_recent_white_a60_24dp"),
        added("Close Thread", "ic_close_24dp", "PostMenu"),
        added("Lock Thread", "ic_lock_dark_a60_24dp", "LockThreads"),
        added("Pin Post", "ic_pin_24dp", "PostMenu"),
        Row(LEAVE, "leave_thread", "ic_remove_friend_red_24dp"),
        added("Delete Thread", "ic_delete_24dp", "PostMenu"),
        Row(COPY_ID, "copy_id", "ic_content_copy_white_a60_24dp"),
    )

    override val cards = CardPlaces(
        listOf(
            listOf(MARK_READ),
            listOf(JOIN, LEAVE, CLOSE, UNARCHIVE, LOCK, EDIT, TAGS, ARCHIVE, COPY_LINK),
            listOf(MUTE, NOTIFICATIONS),
            listOf(PIN, DELETE),
            listOf(COPY_ID),
        ),
        // Other plugins' rows, with Edit Thread.
        others = 1,
    )

    /** Sets the menu's rows up, whenever the thread changes. */
    val setUp: Method = WidgetChannelsListItemThreadActions::class.java
        .getDeclaredMethod("configureUI", WidgetChannelsListItemThreadActions.Model::class.java)

    private val markReadId by lazy { Utils.getResId(MARK_READ, "id") }
    private val titleId by lazy { Utils.getResId(ID + "title", "id") }

    override fun listOf(sheet: AppBottomSheet): LinearLayout? = sheet.view?.findViewById<View>(markReadId)?.parent as? LinearLayout

    /** Also the emojis to react to a post with ([PostReactions]). */
    override fun isTop(view: View): Boolean = view is RecyclerView || isHeader(view, titleId)

    override fun isDanger(key: String) = key == DELETE

    fun isPost(model: WidgetChannelsListItemThreadActions.Model): Boolean = model.parentChannel?.D() in FORUMS

    /** Hides the lines between Discord's groups of rows. */
    fun hideDividers(list: LinearLayout) {
        for (name in dividers) list.findViewById<View>(Utils.getResId(name, "id"))?.visibility = View.GONE
    }
}
