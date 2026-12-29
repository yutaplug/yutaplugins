package com.github.yutaplug.fixes.slashcommands

import android.view.View
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.models.commands.ApplicationCommand
import com.discord.models.commands.ApplicationSubCommand
import com.discord.stores.StoreStream
import com.discord.widgets.chat.input.autocomplete.ApplicationCommandAutocompletable
import com.discord.widgets.chat.input.autocomplete.Autocompletable
import com.discord.widgets.chat.input.autocomplete.adapter.AutocompleteItemViewHolder
import com.github.yutaplug.fixes.FixPatcher

/** Desktop's Copy Command ID: holding a command copies its ID, with Discord's Developer Mode on, as for its other IDs. */
internal object CommandIds {
    fun patch(patcher: FixPatcher) {
        // Not bindCommand: the rows are used again for people, channels and emojis, which have to lose the listener.
        patcher.patch(
            AutocompleteItemViewHolder::class.java.getDeclaredMethod("bind", Autocompletable::class.java),
            Hook { call ->
                val row = (call.thisObject as AutocompleteItemViewHolder).itemView
                val command = (call.args[0] as? ApplicationCommandAutocompletable)?.command
                if (command != null) copyOnHold(row, command) else if (row.isLongClickable) row.setOnLongClickListener(null)
            },
        )
    }

    fun copyOnHold(view: View, command: ApplicationCommand) {
        view.setOnLongClickListener {
            val id = idOf(command)
            if (id == null || !StoreStream.getUserSettings().isDeveloperMode) return@setOnLongClickListener false
            Utils.setClipboard("Command ID", id)
            Utils.showToast("Copied the ID of /${command.name}")
            true
        }
    }

    /** A subcommand has its command's ID. Null for Discord's and Aliucord's own commands, which have none. */
    private fun idOf(command: ApplicationCommand): String? {
        val root = (command as? ApplicationSubCommand)?.rootCommand ?: command
        if (root.builtIn) return null
        return root.id.takeIf { (it.toLongOrNull() ?: 0L) > 0L }
    }
}
