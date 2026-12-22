package com.github.yutaplug.fixes.localedits

import android.content.Context
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.FragmentActivity
import com.aliucord.Utils
import com.aliucord.fragments.InputDialog
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.models.message.Message
import com.discord.stores.StoreMessages
import com.discord.stores.StoreMessagesHolder
import com.discord.stores.StoreStream
import com.discord.utilities.message.LocalMessageCreatorsKt
import com.discord.widgets.chat.list.actions.WidgetChatListActions
import com.discord.widgets.chat.list.model.WidgetChatListModelMessages
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.savedmessages.SavedUi
import java.util.Collections
import java.util.WeakHashMap

/**
 * "Edit Locally" in a message's menu: change what any message says, on this device only and until the app restarts.
 *
 * Discord's stored message keeps its real text, and only the chat's rows are made from a changed copy. So nothing is
 * ever sent, and Discord's own Edit still starts from what was really written. When the message's author edits it, the
 * real text shows again.
 */
internal class LocalEditsFix :
    Fix(
        "EditMessagesLocally",
        "Edit messages locally",
        "Adds Edit Locally to a message's menu: change the text of any message, yours or someone else's. Only you " +
            "see it and nothing is sent. The original text is back when you restart the app.",
    ) {
    /** A message's [text] on this device, over the [original] it was written over. */
    private class LocalText(val original: String, val text: String) {
        /** The last message this was put on and the result, so redraws don't copy it again. */
        var from: Message? = null
        var changed: Message? = null
    }

    /** By message id; used from Discord's background threads too, so only under its own lock. */
    private val texts = object : LinkedHashMap<Long, LocalText>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, LocalText>?) = size > MOST_EDITS
    }
    private val rowId = View.generateViewId()
    private val rows: MutableSet<TextView> = Collections.newSetFromMap(WeakHashMap())

    /** The hook on the chat's rows, only there while a message is changed: it runs for every message shown. */
    private var unhook: Runnable? = null

    private val contentField by lazy { Message::class.java.getDeclaredField("content").apply { isAccessible = true } }

    override fun start(context: Context) {
        patcher.patch(
            WidgetChatListActions::class.java.getDeclaredMethod("configureUI", WidgetChatListActions.Model::class.java),
            Hook { call ->
                try {
                    addRow(call.thisObject as WidgetChatListActions, (call.args[0] as WidgetChatListActions.Model).message)
                } catch (e: Throwable) {
                    logger.error("Couldn't add Edit Locally to the message menu", e)
                }
            },
        )
    }

    override fun stop(context: Context) {
        ArrayList(rows).forEach { (it.parent as? ViewGroup)?.removeView(it) }
        rows.clear()
        unhook = null
        val had = synchronized(texts) { texts.isNotEmpty().also { texts.clear() } }
        if (had) redraw(0L)
    }

    private fun addRow(menu: WidgetChatListActions, message: Message) {
        val list = menu.view?.findViewById<LinearLayout>(Utils.getResId("dialog_chat_actions_container", "id")) ?: return
        val row = SavedUi.addMenuRow(list, rowId, Utils.getResId("dialog_chat_actions_edit", "id")) ?: return
        rows.add(row)
        val type = message.type
        row.visibility = if (!message.isLocal && (type == null || type in WRITTEN)) View.VISIBLE else View.GONE
        row.text = "Edit Locally"
        val icon = SavedUi.discordDrawable(list.context, "ic_edit_24dp")?.mutate()
        // The menu's own icon color, taken from the Reply row it was copied from.
        row.compoundDrawableTintList?.let { icon?.setTintList(it) }
        row.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, null, null)
        row.setOnClickListener {
            val activity = menu.activity ?: return@setOnClickListener
            menu.dismiss()
            ask(activity, message)
        }
    }

    private fun ask(activity: FragmentActivity, message: Message) {
        val original = message.content ?: ""
        val current = synchronized(texts) { texts[message.id]?.takeIf { it.original == original }?.text } ?: original
        val dialog = InputDialog()
        dialog.setTitle("Edit Locally")
            .setDescription(
                "Only you see this, until the app restarts. Nothing is sent. Leave it empty to put the original text back.",
            )
            .setPlaceholderText("Message")
            .setInputType(
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES,
            )
            .setOnOkListener {
                val typed = dialog.input
                dialog.dismiss()
                try {
                    change(message, original, typed)
                } catch (e: Throwable) {
                    logger.error("Couldn't change a message locally", e)
                    Utils.showToast("Couldn't change the message")
                }
            }
        dialog.setOnDialogShownListener {
            dialog.inputLayout.editText?.apply {
                setSingleLine(false)
                maxLines = 8
                setText(current)
                setSelection(text.length)
            }
            dialog.okButton.text = "Save"
        }
        dialog.show(activity.supportFragmentManager, "FixesEditLocally")
    }

    private fun change(message: Message, original: String, typed: String) {
        // The fix was turned off while the dialog was open.
        if (!started) return
        val none = synchronized(texts) {
            texts.remove(message.id)
            if (typed.trim().isNotEmpty() && typed != original) texts[message.id] = LocalText(original, typed)
            texts.isEmpty()
        }
        if (none) {
            unhook?.run()
            unhook = null
        } else if (unhook == null) {
            unhook = hookRows()
        }
        redraw(message.channelId)
    }

    /** Every message in the chat, pins, search and replies becomes rows through this one function of Discord's. */
    private fun hookRows(): Runnable {
        val build = WidgetChatListModelMessages.Companion::class.java.declaredMethods.first { it.name == "getMessageItems" }
        val at = build.parameterTypes.indexOf(Message::class.java)
        return patcher.patch(
            build,
            PreHook { call ->
                try {
                    withLocalText(call.args[at] as Message)?.let { call.args[at] = it }
                } catch (e: Throwable) {
                    logger.error("Couldn't show a locally changed message", e)
                }
            },
        )
    }

    private fun withLocalText(message: Message): Message? = synchronized(texts) {
        val local = texts[message.id] ?: return null
        if (message === local.changed) return null
        if (message === local.from) return local.changed
        // Edited by its author since: show what they wrote.
        if ((message.content ?: "") != local.original) {
            texts.remove(message.id)
            return null
        }
        // Discord's own copy of the message, with nothing changed, then its text.
        val copy = LocalMessageCreatorsKt.createWithReactions(message, LinkedHashMap(message.reactionsMap))
        contentField.set(copy, local.text)
        local.from = message
        local.changed = copy
        copy
    }

    /** Has the open chat make its rows again, as if a message in it had changed. */
    @Suppress("UNCHECKED_CAST")
    private fun redraw(channelId: Long) {
        StoreStream.getDispatcherYesThisIsIntentional().schedule {
            try {
                val holder = StoreMessages::class.java.getDeclaredField("holder").apply { isAccessible = true }
                    .get(StoreStream.getMessages()) as StoreMessagesHolder
                val type = StoreMessagesHolder::class.java
                val loaded = type.getDeclaredField("messages").apply { isAccessible = true }
                val updated = type.getDeclaredField("updatedChannels").apply { isAccessible = true }
                val publish = type.getDeclaredMethod("publishIfUpdated").apply { isAccessible = true }
                synchronized(holder) {
                    val channels = loaded.get(holder) as Map<Long, *>
                    val waiting = updated.get(holder) as MutableSet<Long>
                    // A thread also shows the message it started from, which is another channel's.
                    for (id in listOf(channelId, StoreStream.getChannelsSelected().id)) if (channels.containsKey(id)) waiting.add(id)
                    publish.invoke(holder)
                }
            } catch (e: Throwable) {
                logger.error("Couldn't redraw the chat after a local edit", e)
            }
        }
    }

    private companion object {
        const val MOST_EDITS = 200

        /** Messages people and apps write: normal ones, replies, and slash and message commands' answers. */
        val WRITTEN = setOf(0, 19, 20, 23)
    }
}
