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
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.copytoast.CopiedMessage

/**
 * "Copy Raw" and "View Raw" rows in the message long-press menu, each with an option to hide it. View Raw opens
 * [RawMessagePage]: the message's text as typed (with its markdown, mentions and emoji codes), and everything the app
 * knows about the message as JSON, each with a copy button. Copy Raw copies that text straight away.
 */
internal class ViewRawFix :
    Fix(
        "ViewRaw",
        "View raw messages",
        "Adds Copy Raw and View Raw to the message menu: copy a message's text with its markdown right away, " +
            "or see its text as it was typed and all of its data. Either can be hidden in the options.",
    ) {
    private val viewOption = FixOption(
        "viewRawShowView",
        "View Raw in the message menu",
        "Opens the message's raw text and data.",
        true,
    )

    private val copyOption = FixOption(
        "viewRawShowCopy",
        "Copy Raw in the message menu",
        "Copies the message's text as it was typed, with its markdown, mentions and emoji codes.",
        true,
    )

    override val fixOptions get() = listOf(copyOption, viewOption)

    private val viewRowId = View.generateViewId()
    private val copyRowId = View.generateViewId()

    override fun start(context: Context) {
        patcher.patch(
            WidgetChatListActions::class.java.getDeclaredMethod("configureUI", WidgetChatListActions.Model::class.java),
            Hook { call ->
                try {
                    showRows(call.thisObject as WidgetChatListActions, call.args[0] as WidgetChatListActions.Model)
                } catch (error: Throwable) {
                    logger.error("Couldn't add View Raw to the message menu", error)
                }
            },
        )
    }

    override fun stop(context: Context) {
        RawJson.forget()
    }

    private fun showRows(menu: WidgetChatListActions, model: WidgetChatListActions.Model) {
        val list = menu.view?.findViewById<LinearLayout>(Utils.getResId("dialog_chat_actions_container", "id")) ?: return
        // configureUI runs again whenever the message changes: the listeners then use its newest state.
        val message = model.message
        val text = message.content.orEmpty()

        // Copy Raw first, then View Raw, like the old ViewRaw plugin (rows are added in the order they're made).
        // A message with no text (only files or an embed) has nothing to copy.
        val copyRow = rowIn(list, copyRowId, "Copy Raw", null)
        copyRow?.visibility = if (isOptionOn(copyOption) && text.isNotEmpty()) View.VISIBLE else View.GONE
        copyRow?.setOnClickListener {
            Utils.setClipboard("Message", text)
            CopiedMessage.show("Copied raw text")
            menu.dismiss()
        }

        val viewRow = rowIn(list, viewRowId, "View Raw", "ic_embed_white_24dp")
        viewRow?.visibility = if (isOptionOn(viewOption)) View.VISIBLE else View.GONE
        viewRow?.setOnClickListener { view ->
            menu.dismiss()
            Utils.openPageWithProxy(view.context, RawMessagePage(message))
        }
    }

    /** The row [id] in [list], or a new one added at its end. */
    private fun rowIn(list: LinearLayout, id: Int, label: String, iconName: String?): TextView? =
        list.findViewById(id) ?: copyRow(list, id, label, iconName)

    /**
     * The menu's own Copy Text row (its padding, font and tinted icon), relabeled, at the end of the menu. [iconName]
     * replaces its copy icon, or null keeps it.
     */
    private fun copyRow(list: LinearLayout, id: Int, label: String, iconName: String?): TextView? {
        val context = list.context
        val menuLayout = Utils.getResId("widget_chat_list_actions", "layout")
        val source = LayoutInflater.from(context).inflate(menuLayout, null) as ViewGroup
        val row = source.findViewById<TextView>(Utils.getResId("dialog_chat_actions_copy", "id")) ?: return null
        (row.parent as ViewGroup).removeView(row)
        row.id = id
        row.text = label
        // The row's style tints its start icon (colorInteractiveNormal), and keeps doing so for a new drawable.
        val icon = if (iconName == null) 0 else Utils.getResId(iconName, "drawable")
        if (icon != 0) {
            row.setCompoundDrawablesRelativeWithIntrinsicBounds(ContextCompat.getDrawable(context, icon), null, null, null)
        }
        list.addView(row)
        return row
    }
}
