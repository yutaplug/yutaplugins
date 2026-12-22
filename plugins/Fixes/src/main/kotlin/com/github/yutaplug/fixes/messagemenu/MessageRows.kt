package com.github.yutaplug.fixes.messagemenu

import android.graphics.drawable.Drawable
import android.view.View
import android.widget.LinearLayout
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.discord.app.AppBottomSheet
import com.github.yutaplug.fixes.Fixes
import com.github.yutaplug.fixes.forward.ForwardFix
import com.github.yutaplug.fixes.modernlayout.DoubleTapHint

/** The rows of the menu from holding a message. */
internal object MessageRows : MenuRows("messageMenu", "ModernMessageMenu") {
    /** Fixes' own rows ([AuthorRows]). */
    const val MESSAGE = "fixes:message"
    const val MENTION = "fixes:mention"

    const val REMINDER = "text:Create Reminder"
    const val APPS = "text:Apps"

    private const val PIN = "pin"
    private const val SHARE = "share"

    override val hiddenAtFirst = setOf(MESSAGE, MENTION)

    /** Pin or Unpin. */
    override val changingTexts = setOf(PIN)

    override val sameRow = mapOf(
        "Remove Bookmark" to "Bookmark Message",
        "Edit Reminder" to "Create Reminder",
        "Show original" to "Translate",
    )

    override val rows = listOf(
        added("View Edit History", "ic_history_white_24dp", "BetterMessageLogger"),
        added("Remove From Log", "ic_delete_24dp", "BetterMessageLogger"),
        Row("resend", "resend_message", "ic_resend_24dp"),
        Row("edit", "edit", "ic_edit_24dp"),
        added("Edit Locally", "ic_edit_24dp", "EditMessagesLocally"),
        Row("reply", "message_action_reply", "ic_reply_24dp"),
        added("Forward", "ic_reply_24dp", "ForwardMessages"),
        Row("start_thread", "create_thread", "ic_thread"),
        Row("copy", "copy_text", "ic_copy_24dp"),
        added("Copy Message Link", "ic_link_white_24dp", "MessageLinkContext"),
        added("Copy Translated Text", "ic_copy_24dp", "TranslateMessages"),
        Row("delete", "delete", "ic_delete_24dp"),
        Row("profile", "profile", "ic_profile_24dp"),
        Row("manage_reactions", "reactions", "ic_reaction_24dp"),
        Row("remove_all_reactions", "remove_all_reactions", "ic_remove_reaction_24dp"),
        Row("publish", "news_channel_publish", "ic_publish_24dp"),
        Row(PIN, "pin", "ic_pin_24dp"),
        added("Bookmark Message", "ic_bookmark_24dp", "MessageBookmarks"),
        added("Create Reminder", "ic_clock_24dp", "MessageReminders"),
        Row(SHARE, "share", "ic_share_24dp"),
        Row("mark_unread", "mark_unread", "ic_mark_unread_24dp"),
        Row(MESSAGE, "user_profile_message", "ic_chat_message_white_24dp"),
        Row(MENTION, "mention", "ic_mentions_white_24dp"),
        Row("copy_id", "copy_id", "ic_copy_24dp"),
        Row("report", "report", "ic_flag_24dp"),
        added("Search Image", "ic_search_white_24dp", "ReverseImageSearch"),
        added("Apps", "ic_apps_24dp", "MessageApps"),
        added("Copy Raw", "ic_copy_24dp", "ViewRaw", "viewRawShowCopy"),
        added("View Raw", "ic_embed_white_24dp", "ViewRaw", "viewRawShowView"),
        added("Translate", "ic_locale_24dp", "TranslateMessages"),
    )

    private val danger = listOf("remove_all_reactions", "text:Remove From Log", "report", "delete")

    /** First what answers the message, then the rest, then what deletes or reports it. */
    override val cards = CardPlaces(
        listOf(
            listOf("resend", "edit", "text:Edit Locally", "reply", "text:Forward", "start_thread"),
            listOf(
                "publish", "copy", "text:Copy Translated Text", "text:Translate", "mark_unread", PIN, "text:Bookmark Message",
                REMINDER, APPS, MESSAGE, MENTION, SHARE, "text:Copy Message Link", "manage_reactions", "profile",
                "text:Search Image", "text:View Edit History", "text:Copy Raw", "text:View Raw", "copy_id",
            ),
            danger,
        ),
        others = 1,
    )

    private val listId by lazy { Utils.getResId("dialog_chat_actions_container", "id") }

    override fun listOf(sheet: AppBottomSheet): LinearLayout? = sheet.view?.findViewById(listId)

    /** The emojis to react with, and what a double tap does. */
    override fun isTop(view: View) = view is RecyclerView || view.tag == DoubleTapHint.TAG

    override fun idOf(key: String) = "dialog_chat_actions_$key"

    /** The Copy message link fix turns Share into that. */
    private fun copiesLink(plugin: Fixes) = plugin.fixes.any { it.id == "CopyUrlInsteadOfShare" && it.started }

    override fun otherLabel(key: String, plugin: Fixes) = if (key == SHARE && copiesLink(plugin)) "copy_message_link" else null

    override fun otherIcon(key: String, plugin: Fixes) = if (key == SHARE && copiesLink(plugin)) "ic_link_white_24dp" else null

    /** Forward's arrow is the reply arrow turned around. */
    override fun shownIcon(row: Row, icon: Drawable) = if (row.from == "ForwardMessages") ForwardFix.Mirrored(icon) else icon

    override fun isDanger(key: String) = key in danger
}
