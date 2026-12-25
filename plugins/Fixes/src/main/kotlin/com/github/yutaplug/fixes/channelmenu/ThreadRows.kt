package com.github.yutaplug.fixes.channelmenu

import android.view.View
import android.widget.LinearLayout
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

    /** The lines above Edit Thread and Copy ID. */
    val dividers = listOf(ID + "divider", ID + "developer_divider")

    /** It has the thread's name in it. */
    override val changingTexts = setOf(MUTE)

    override val sameRow = mapOf(
        "Unlock Thread" to "Lock Thread",
        "Lock Post" to "Lock Thread",
        "Unlock Post" to "Lock Thread",
    )

    override val rows = listOf(
        Row(MARK_READ, "mark_as_read", "ic_visibility_white_24dp"),
        Row(MUTE, "mute_thread", "ic_notifications_white_a60_24dp"),
        Row(NOTIFICATIONS, "notification_settings", "ic_notifications_settings_white_a60_24dp"),
        added("Copy Link", "ic_link_white_24dp", "CopyLinks"),
        Row(EDIT, "edit_thread", "ic_edit_white_a60_24dp"),
        added("Change Tags", "ic_edit_24dp", "ForumTagFix"),
        Row(ARCHIVE, "archive_settings", "ic_recent_white_a60_24dp"),
        Row(UNARCHIVE, "unarchive_thread", "ic_recent_white_a60_24dp"),
        added("Lock Thread", "ic_lock_dark_a60_24dp", "LockThreads"),
        Row(LEAVE, "leave_thread", "ic_remove_friend_red_24dp"),
        Row(COPY_ID, "copy_id", "ic_content_copy_white_a60_24dp"),
    )

    override val cards = CardPlaces(
        listOf(
            listOf(COPY_LINK),
            listOf(MARK_READ, MUTE, NOTIFICATIONS),
            listOf(EDIT, TAGS, ARCHIVE, UNARCHIVE, LOCK),
            listOf(LEAVE),
            listOf(COPY_ID),
        ),
        // Other plugins' rows, with Edit Thread.
        others = 2,
    )

    /** Sets the menu's rows up, whenever the thread changes. */
    val setUp: Method = WidgetChannelsListItemThreadActions::class.java
        .getDeclaredMethod("configureUI", WidgetChannelsListItemThreadActions.Model::class.java)

    private val markReadId by lazy { Utils.getResId(MARK_READ, "id") }
    private val titleId by lazy { Utils.getResId(ID + "title", "id") }

    override fun listOf(sheet: AppBottomSheet): LinearLayout? = sheet.view?.findViewById<View>(markReadId)?.parent as? LinearLayout

    override fun isTop(view: View): Boolean = isHeader(view, titleId)

    override fun isDanger(key: String) = key == LEAVE

    /** Hides the lines between Discord's groups of rows. */
    fun hideDividers(list: LinearLayout) {
        for (name in dividers) list.findViewById<View>(Utils.getResId(name, "id"))?.visibility = View.GONE
    }
}
