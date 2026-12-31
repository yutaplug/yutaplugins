package com.github.yutaplug.fixes.builtincommands

import android.content.Context
import android.view.View
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.api.commands.ApplicationCommandType
import com.discord.models.commands.ApplicationCommand
import com.discord.stores.BuiltInCommands
import com.discord.stores.StoreStream
import com.discord.views.SearchInputView
import com.discord.widgets.chat.input.WidgetChatInput
import com.discord.widgets.chat.input.`WidgetChatInput$configureSendListeners$2`
import com.discord.widgets.chat.input.gifpicker.WidgetGifPickerSearch
import com.discord.widgets.chat.input.models.ApplicationCommandData
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixAction

/**
 * Newer Discord's built-in slash commands. 126.21 only has the ones that change the text you send, and sends whatever a
 * built-in command returns as a message, so the new ones are listed with those but run here.
 */
internal class BuiltInCommandsFix :
    Fix(
        "BuiltInCommands",
        "Newer built-in commands",
        "Adds newer Discord's built-in commands: /ban, /gif, /kick, /leave (in groups), /msg, /nick, /schedule, /sticker, " +
            "/thread, /timeout and /tts. Each shows where you're allowed to use it.",
    ) {
    private val chat by lazy { ChatCommands(logger) }

    /** Every new command, by its id. */
    private val added: Map<String, NewCommand> by lazy {
        val commands = chat.all + ModerationCommands(logger).all + ScheduleCommand(logger).command
        commands.associateBy { it.listed.id }
    }

    /** 126.21's own commands whose text is different now, by their id. */
    private val changed: Map<String, ApplicationCommand> by lazy {
        listOf(appending(-2L, "tableflip", "(╯°□°)╯︵ ┻━┻"), appending(-3L, "unflip", "┬─┬ノ( º _ ºノ)")).associateBy { it.id }
    }

    // Not isPage: the cog would open the list right away, which nobody expects behind this fix's settings.
    override val fixActions
        get() = listOf(
            FixAction("Scheduled messages", "See, change or cancel the messages you made with /schedule.") {
                Utils.openPageWithProxy(it, ScheduledMessagesPage())
            },
        )

    override fun start(context: Context) {
        patcher.patch(
            BuiltInCommands::class.java.getDeclaredMethod("getBuiltInCommands"),
            Hook { call ->
                try {
                    call.result = withNew(call.result as? List<*> ?: return@Hook)
                } catch (e: Throwable) {
                    logger.error("Couldn't list the new commands", e)
                }
            },
        )
        patcher.patch(
            `WidgetChatInput$configureSendListeners$2`::class.java.getDeclaredMethod(
                "invoke",
                List::class.java,
                ApplicationCommandData::class.java,
                Function1::class.java,
            ),
            PreHook { call ->
                val data = call.args[1] as? ApplicationCommandData ?: return@PreHook
                if (data.applicationCommand.applicationId != BUILT_IN_APP) return@PreHook
                val command = added[data.applicationCommand.id] ?: return@PreHook
                call.result = null
                try {
                    val hasFiles = !(call.args[0] as? List<*>).isNullOrEmpty()
                    run(command, data, (call.thisObject as `WidgetChatInput$configureSendListeners$2`).`this$0`, hasFiles)
                } catch (e: Throwable) {
                    logger.error("/${command.name} failed", e)
                    Utils.showToast("/${command.name} didn't work")
                }
            },
        )
        patcher.patch(
            WidgetGifPickerSearch::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook { call ->
                val search = chat.gifSearch ?: return@Hook
                chat.gifSearch = null
                (call.args[0] as View).findViewById<SearchInputView>(Utils.getResId("search_input", "id"))?.setText(search)
            },
        )
    }

    override fun stop(context: Context) {
        chat.gifSearch = null
    }

    /** [listed] with the new commands you can use in the open channel among Discord's own, by name. */
    private fun withNew(listed: List<*>): ArrayList<Any?> {
        val channel = StoreStream.getChannelsSelected().id.let { StoreStream.getChannels().getChannel(it) }
        val mine = channel?.let { StoreStream.getPermissions().permissionsByChannel[it.k()] }
        val builtIn = ArrayList<ApplicationCommand>()
        // Aliucord's commands and those of its plugins.
        val others = ArrayList<Any?>()
        for (command in listed) {
            if (command !is ApplicationCommand || command.applicationId != BUILT_IN_APP) {
                others.add(command)
            } else if (!added.containsKey(command.id)) {
                builtIn.add(changed[command.id] ?: command)
            }
        }
        if (channel != null) {
            for (command in added.values) if (command.allowed(channel, mine)) builtIn.add(command.listed)
        }
        builtIn.sortWith(Comparator { a, b -> a.name.compareTo(b.name) })
        val all = ArrayList<Any?>(builtIn.size + others.size)
        all.addAll(builtIn)
        all.addAll(others)
        return all
    }

    private fun run(command: NewCommand, data: ApplicationCommandData, box: WidgetChatInput, hasFiles: Boolean) {
        val screen = box.activity ?: return
        val channel = StoreStream.getChannels().getChannel(StoreStream.getChannelsSelected().id) ?: return
        if (hasFiles) {
            Utils.showToast("/${command.name} can't send files")
            return
        }
        if (!command.allowed(channel, StoreStream.getPermissions().permissionsByChannel[channel.k()])) {
            Utils.showToast("You can't use /${command.name} here")
            return
        }
        val values = HashMap<String, String>()
        for (value in data.values) values[value.name] = value.value?.toString() ?: ""
        WidgetChatInput.`access$getViewModel$p`(box).onCommandUsed(data)
        val clear = { if (box.view != null) WidgetChatInput.`clearInput$default`(box, false, true, 0, null) }
        if (!command.clearsLater) clear()
        command.run(CommandUse(screen, channel, values, clear))
    }

    /** One of 126.21's commands that put [text] after your message. */
    private fun appending(id: Long, name: String, text: String): ApplicationCommand = CommandParts.builtIn(
        id,
        name,
        "Appends $text to your message.",
        listOf(
            CommandParts.option(
                ApplicationCommandType.STRING,
                "message",
                CommandParts.string("command_${name}_message_description", "Your message"),
                false,
            ),
        ),
    ) { values -> "${values["message"] ?: ""} $text".trim() }

    private companion object {
        const val BUILT_IN_APP = -1L
    }
}
