package com.github.yutaplug.fixes.viewraw

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.widgets.chat.list.actions.WidgetChatListActions
import com.github.yutaplug.fixes.Fix

/**
 * A "View Raw" row in the message long-press menu. It opens [RawMessagePage]: the message's text as typed (with its
 * markdown, mentions and emoji codes), and everything the app knows about the message as JSON, each with a copy button.
 */
internal class ViewRawFix :
    Fix(
        "ViewRaw",
        "View raw messages",
        "Adds View Raw to the message menu: see a message's text as it was typed, with its markdown, and all of " +
            "its data, and copy either.",
    ) {
    private val rowId = View.generateViewId()

    override fun start(context: Context) {
        patcher.patch(
            WidgetChatListActions::class.java.getDeclaredMethod("configureUI", WidgetChatListActions.Model::class.java),
            Hook { call ->
                try {
                    showRow(call.thisObject as WidgetChatListActions, call.args[0] as WidgetChatListActions.Model)
                } catch (error: Throwable) {
                    logger.error("Couldn't add View Raw to the message menu", error)
                }
            },
        )
    }

    override fun stop(context: Context) {
        RawJson.forget()
    }

    private fun showRow(menu: WidgetChatListActions, model: WidgetChatListActions.Model) {
        val list = menu.view?.findViewById<LinearLayout>(Utils.getResId("dialog_chat_actions_container", "id")) ?: return
        val row = list.findViewById<TextView>(rowId) ?: copyRow(list) ?: return
        // configureUI runs again whenever the message changes: the listener then shows its newest state.
        val message = model.message
        row.setOnClickListener { view ->
            menu.dismiss()
            Utils.openPageWithProxy(view.context, RawMessagePage(message))
        }
    }

    /** The menu's own Copy Text row (its padding, font and tinted icon), relabeled, at the end of the menu. */
    private fun copyRow(list: LinearLayout): TextView? {
        val context = list.context
        val menuLayout = Utils.getResId("widget_chat_list_actions", "layout")
        val source = LayoutInflater.from(context).inflate(menuLayout, null) as ViewGroup
        val row = source.findViewById<TextView>(Utils.getResId("dialog_chat_actions_copy", "id")) ?: return null
        (row.parent as ViewGroup).removeView(row)
        row.id = rowId
        row.text = "View Raw"
        row.visibility = View.VISIBLE
        // The row's style tints its start icon (colorInteractiveNormal), and keeps doing so for a new drawable.
        val icon = Utils.getResId("ic_embed_white_24dp", "drawable")
        if (icon != 0) {
            row.setCompoundDrawablesRelativeWithIntrinsicBounds(ContextCompat.getDrawable(context, icon), null, null, null)
        }
        list.addView(row)
        return row
    }
}
