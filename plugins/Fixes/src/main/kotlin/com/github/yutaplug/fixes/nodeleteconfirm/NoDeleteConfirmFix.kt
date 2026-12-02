package com.github.yutaplug.fixes.nodeleteconfirm

import android.content.Context
import androidx.fragment.app.FragmentManager
import com.aliucord.patcher.InsteadHook
import com.discord.models.message.Message
import com.discord.stores.StoreStream
import com.discord.widgets.chat.list.actions.MessageActionDialogs
import com.github.yutaplug.fixes.Fix

/**
 * Delete Message in a message's menu deletes it right away. The menu asks first through
 * `MessageActionDialogs.showDeleteMessageConfirmation`, whose Delete button deletes the message and then runs its
 * `onSuccess` (closing the menu); that's done here without the dialog.
 */
internal class NoDeleteConfirmFix :
    Fix(
        "1ClickDelete",
        "No delete confirmation",
        "Delete Message in a message's menu deletes it right away, without asking if you're sure.",
    ) {
    override fun start(context: Context) {
        patcher.patch(
            // (fragment manager, context, message, onSuccess); found by name, since onSuccess is Discord's Function0.
            MessageActionDialogs::class.java.declaredMethods.first {
                it.name == "showDeleteMessageConfirmation" && it.parameterTypes.size == 4 &&
                    it.parameterTypes[0] == FragmentManager::class.java && it.parameterTypes[2] == Message::class.java
            },
            InsteadHook { call ->
                StoreStream.getMessages().deleteMessage(call.args[2] as Message)
                // A Kotlin Function0: called by reflection, since Discord ships those classes renamed (see CLAUDE.md).
                val onSuccess = call.args[3] ?: return@InsteadHook null
                onSuccess.javaClass.getMethod("invoke").invoke(onSuccess)
                null
            },
        )
    }

    override fun stop(context: Context) {}
}
