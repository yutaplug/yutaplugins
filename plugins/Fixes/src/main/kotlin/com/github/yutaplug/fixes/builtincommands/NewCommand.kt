package com.github.yutaplug.fixes.builtincommands

import androidx.fragment.app.FragmentActivity
import com.aliucord.Utils
import com.discord.api.channel.Channel
import com.discord.api.commands.ApplicationCommandType
import com.discord.api.commands.CommandChoice
import com.discord.models.commands.ApplicationCommand
import com.discord.models.commands.ApplicationCommandOption
import com.discord.models.commands.BuiltInCommand

/** One use of a command: where it was sent, and what was typed for its options. */
internal class CommandUse(
    val screen: FragmentActivity,
    val channel: Channel,
    private val values: Map<String, String>,
    /** Empties the chat box. Already done, unless the command [NewCommand.clearsLater]. */
    val clear: () -> Unit,
) {
    val channelId: Long get() = channel.k()
    val guildId: Long get() = channel.i()

    /** What was typed for the option [name], or "" when it was left out. */
    fun text(name: String): String = values[name]?.trim() ?: ""

    fun id(name: String): Long? = text(name).toLongOrNull()
}

/**
 * A command newer Discord has built in and 126.21 doesn't. [id] and [name] are the web client's. [allowed] gets the
 * open channel and your permissions there, and [run] is called on the main thread.
 */
internal class NewCommand(
    val id: Long,
    val name: String,
    description: String,
    options: List<ApplicationCommandOption>,
    val clearsLater: Boolean = false,
    val allowed: (Channel, Long?) -> Boolean,
    val run: (CommandUse) -> Unit,
) {
    /** The command as Discord lists it. It's never run by Discord itself, so it has nothing to run. */
    val listed: ApplicationCommand = CommandParts.builtIn(id, name, description, options, null)
}

/** Makes the parts of Discord's commands. */
internal object CommandParts {
    private const val BUILT_IN_APP = -1L

    private val descriptionField by lazy {
        ApplicationCommand::class.java.getDeclaredField("description").apply { isAccessible = true }
    }

    /** One of 126.21's own texts, which has many of these commands' already, or [fallback] without it. */
    fun string(name: String, fallback: String): String {
        val id = Utils.getResId(name, "string")
        return if (id == 0) fallback else Utils.appContext.getString(id)
    }

    fun builtIn(
        id: Long,
        name: String,
        description: String,
        options: List<ApplicationCommandOption>,
        execute: ((Map<String, Any?>) -> String)?,
    ): ApplicationCommand {
        // The constructor only takes a resource for the description.
        val command = BuiltInCommand(id.toString(), BUILT_IN_APP, name, null, options, execute)
        descriptionField.set(command, description)
        return command
    }

    fun option(
        type: ApplicationCommandType,
        name: String,
        description: String,
        required: Boolean = true,
        choices: List<CommandChoice> = emptyList(),
    ): ApplicationCommandOption =
        Utils.createCommandOption(type = type, name = name, description = description, required = required, choices = choices)
}
