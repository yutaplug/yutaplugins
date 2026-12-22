package com.github.yutaplug.fixes.messagemenu

import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Utils
import com.discord.models.user.CoreUser
import com.discord.stores.StoreStream
import com.discord.utilities.channel.ChannelSelector
import com.discord.widgets.chat.list.actions.WidgetChatListActions
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.messagegestures.QuickActions
import com.github.yutaplug.fixes.savedmessages.SavedUi

/**
 * Newer Discord's Message and Mention in the message menu: open a DM with whoever wrote the message, or put their
 * mention in the chat box. Hidden until the user puts them in the menu, and only made then.
 */
internal class AuthorRows(private val layout: MenuLayout) {
    private val messageId = View.generateViewId()
    private val mentionId = View.generateViewId()
    private val replyId by lazy { Utils.getResId("dialog_chat_actions_reply", "id") }
    private val unreadId by lazy { Utils.getResId("dialog_chat_actions_mark_unread", "id") }

    /** Puts the wanted rows in [list] for the menu's message, or hides the ones it can't have. */
    fun update(menu: WidgetChatListActions, list: LinearLayout, model: WidgetChatListActions.Model) {
        val message = model.message
        val author = message.author
        val someoneElse = author != null && !message.isWebhook && !QuickActions.isOwn(message)
        // Where you can reply, there's a chat box to write in.
        val canWrite = list.findViewById<View>(replyId)?.visibility == View.VISIBLE
        val mention = row(list, mentionId, MessageRows.MENTION, someoneElse && canWrite)
        mention?.setOnClickListener {
            StoreStream.getChat().appendMention(CoreUser(author), model.channel?.i() ?: 0L)
            menu.dismiss()
            QuickActions.openKeyboard(null)
        }
        val inTheirDm = model.channel?.D() == DM
        val direct = row(list, messageId, MessageRows.MESSAGE, someoneElse && !inTheirDm && !message.isLocal)
        direct?.setOnClickListener {
            ChannelSelector.getInstance().findAndSetDirectMessage(Utils.appContext, CoreUser(author).id)
            menu.dismiss()
        }
    }

    /** The row for [key], or null when it isn't shown. */
    private fun row(list: LinearLayout, id: Int, key: String, fits: Boolean): TextView? {
        val made = list.findViewById<TextView>(id)
        if (!fits || layout.placeOf(key) == Place.HIDDEN) {
            made?.visibility = View.GONE
            return null
        }
        val row = made ?: SavedUi.addMenuRow(list, id, unreadId)?.also {
            it.tag = key
            it.text = layout.labelOf(key, list.context)
            val icon = layout.iconOf(key, list.context)
            icon?.setTint(ThemeUi.color(list.context, "colorInteractiveNormal", 0xffb9bbbe.toInt()))
            it.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, null, null)
        }
        row?.visibility = View.VISIBLE
        return row
    }

    private companion object {
        const val DM = 1
    }
}
