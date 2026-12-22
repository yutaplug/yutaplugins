package com.github.yutaplug.fixes.messagelinkcopy

import android.content.Context
import android.view.View
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.widgets.chat.list.actions.WidgetChatListActions
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.ThemeUi

/**
 * 126.21's message menu has Share, which only opens Android's share sheet with a link into the app, and no way to
 * copy the message's link. Newer Discord has "Copy Message Link". The Share row becomes that: same place, a link
 * icon, and tapping it copies `https://discord.com/channels/<server or @me>/<channel>/<message>`.
 */
internal class CopyLinkFix :
    Fix(
        "CopyUrlInsteadOfShare",
        "Copy message link",
        "Replaces Share in the message menu with Copy Message Link, which copies the message's link like newer " +
            "Discord.",
    ) {
    /** Adds a row of its own with the same text, so the menu had it twice. */
    override val alsoReplaces get() = listOf("MessageLinkContext")

    override fun start(context: Context) {
        patcher.patch(
            WidgetChatListActions::class.java.getDeclaredMethod("configureUI", WidgetChatListActions.Model::class.java),
            Hook { call ->
                try {
                    turnIntoCopyLink(call.thisObject as WidgetChatListActions, call.args[0] as WidgetChatListActions.Model)
                } catch (e: Throwable) {
                    // Discord's own Share row stays.
                    logger.error("Couldn't add Copy Message Link to the message menu", e)
                }
            },
        )
    }

    override fun stop(context: Context) {}

    private fun turnIntoCopyLink(menu: WidgetChatListActions, model: WidgetChatListActions.Model) {
        val row = menu.view?.findViewById<TextView>(Utils.getResId("dialog_chat_actions_share", "id")) ?: return
        val message = model.message
        // Messages still being sent (or that failed) have no link yet.
        if (message.isLocal || message.id <= 0L) {
            row.visibility = View.GONE
            return
        }
        val ctx = row.context
        val label = Utils.getResId("copy_message_link", "string")
        row.text = if (label != 0) ctx.getString(label) else "Copy Message Link"
        val iconId = Utils.getResId("ic_link_white_24dp", "drawable")
        if (iconId != 0) {
            // The menu's icons are tinted colorInteractiveNormal by the layout; this one is plain white, so tint it too.
            val icon = ContextCompat.getDrawable(ctx, iconId)?.mutate()
            icon?.setTint(ThemeUi.color(ctx, "colorInteractiveNormal", 0xffb9bbbe.toInt()))
            row.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, null, null)
        }
        row.visibility = View.VISIBLE
        val serverId = model.guild?.id ?: model.channel?.i() ?: 0L
        val link = "https://discord.com/channels/${if (serverId == 0L) "@me" else serverId.toString()}/" +
            "${message.channelId}/${message.id}"
        row.setOnClickListener {
            // Discord's own copy, with its "Copied to clipboard" toast.
            b.a.d.m.c(it.context, link, 0, 4)
            menu.dismiss()
        }
    }
}
