package com.github.yutaplug.fixes.activities

import com.aliucord.Logger
import com.aliucord.patcher.Hook
import com.discord.models.commands.Application
import com.discord.models.commands.ApplicationCommand
import com.discord.models.commands.ApplicationSubCommand
import com.discord.stores.StoreApplicationInteractions
import com.discord.widgets.chat.input.autocomplete.ApplicationCommandAutocompletable
import com.discord.widgets.chat.input.autocomplete.AutocompleteViewModel
import com.discord.widgets.chat.input.models.ApplicationCommandData
import com.github.yutaplug.fixes.FixPatcher
import com.github.yutaplug.fixes.frecents.FrecencyStore
import java.lang.ref.WeakReference

/**
 * The app launcher's link to the chat box: a command tapped in the launcher goes into the chat box the way Discord's
 * own picker puts one there (its autocomplete's `selectAutocompleteItem`), and every command sent counts as used in
 * your account's recents (the frecency settings' app commands), like newer Discord.
 */
internal object CommandPicker {
    private val logger = Logger("Fixes/Activities")

    /** The chat box's autocomplete, the one made last (the chat on screen). Weak: it belongs to that screen. */
    @Volatile private var autocomplete: WeakReference<AutocompleteViewModel>? = null

    fun start(patcher: FixPatcher) {
        // Made once per chat box, so cheap to follow.
        for (constructor in AutocompleteViewModel::class.java.declaredConstructors) {
            if (constructor.parameterTypes.size < 8) continue
            patcher.patch(constructor, Hook { call -> autocomplete = WeakReference(call.thisObject as AutocompleteViewModel) })
        }
        // Once per command sent.
        val send = StoreApplicationInteractions::class.java.declaredMethods.firstOrNull {
            it.name == "sendApplicationCommand" && it.parameterTypes.any { type -> type == ApplicationCommandData::class.java }
        }
        if (send == null) {
            logger.warn("No sendApplicationCommand: sent commands won't count as recent")
        } else {
            patcher.patch(
                send,
                Hook { call ->
                    val data = call.args.firstOrNull { it is ApplicationCommandData } as? ApplicationCommandData ?: return@Hook
                    val command = data.applicationCommand
                    // Discord's and Aliucord's built-in commands aren't apps' commands.
                    if (command.builtIn) return@Hook
                    keyOf(command)?.let { FrecencyStore.commandUsed(it) }
                },
            )
        }
    }

    fun stop() {
        autocomplete = null
    }

    /** Puts [command] into the chat box, ready for its options. False when there's no chat box to put it in. */
    fun pick(app: Application, command: ApplicationCommand): Boolean {
        val model = autocomplete?.get() ?: return false
        return try {
            model.selectAutocompleteItem(ApplicationCommandAutocompletable(app, command, true, true))
            true
        } catch (e: Throwable) {
            logger.error("Couldn't put /${command.name} in the chat box", e)
            false
        }
    }

    /**
     * How newer Discord keys a command in its recents (docs.discord.food: Application Command Frecency): the id of the
     * command, then a NUL and the subcommand (with its group) for a subcommand, then `:` and the server for a command
     * made in one server.
     */
    fun keyOf(command: ApplicationCommand): String? {
        val sub = command as? ApplicationSubCommand
        val root = sub?.rootCommand ?: command
        val id = root.id
        if (id.toLongOrNull() == null) return null
        val path = sub?.let { listOfNotNull(it.parentGroupName, it.subCommandName).joinToString(" ") }
        val key = StringBuilder(id)
        if (path != null && path.isNotEmpty()) key.append('\u0000').append(path)
        command.guildId?.let { key.append(':').append(it) }
        return key.toString()
    }

    /** The command id and subcommand path a recents key names (the server part left out). */
    fun parseKey(key: String): Pair<String, String> {
        val withoutServer = key.substringBefore(':')
        val id = withoutServer.substringBefore('\u0000')
        val path = if (withoutServer.length > id.length) withoutServer.substring(id.length + 1) else ""
        return id to path
    }

    /** Whether [command] (as the chat box picks it) is the one [id] and [path] name. */
    fun matches(command: ApplicationCommand, id: String, path: String): Boolean {
        val sub = command as? ApplicationSubCommand
        if (sub == null) return path.isEmpty() && command.id == id
        if (sub.rootCommand.id != id) return false
        return listOfNotNull(sub.parentGroupName, sub.subCommandName).joinToString(" ") == path
    }
}
