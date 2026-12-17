package com.github.yutaplug.fixes.slashcommands

import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.api.commands.ApplicationCommandType
import com.discord.models.commands.ApplicationCommandOption
import com.discord.widgets.chat.input.autocomplete.AutocompleteViewModel
import com.discord.widgets.chat.input.autocomplete.Event
import com.discord.widgets.chat.input.models.InputSelectionModel
import com.github.yutaplug.fixes.FixPatcher
import com.lytefast.flexinput.model.Attachment
import rx.Observable
import java.lang.ref.WeakReference

/**
 * Commands' file options (an app's `image`):
 * - The chat box is told to open the media picker through a subject that keeps its last event, and the chat box
 *   subscribes to it again whenever the chat comes back to the front. So the picker, opened once for an option, opened
 *   again after leaving the app and coming back, even with the command long gone. Old events are now skipped.
 * - An image from the keyboard or the clipboard goes to the option picked last, which may be none, or one of another
 *   command; then it was lost. It now goes to a file option of the command in the chat box.
 */
internal class ImageOptions(private val patcher: FixPatcher) {
    private val lastInput by lazy {
        AutocompleteViewModel::class.java.getDeclaredField("lastChatInputModel").apply { isAccessible = true }
    }
    private val selected by lazy {
        AutocompleteViewModel::class.java.getDeclaredField("selectedOptionForAttachment").apply { isAccessible = true }
    }

    /** A file put in an option that wasn't written yet: Discord takes the new option for a tapped one and previews it. */
    private var added: WeakReference<Attachment<*>>? = null

    fun start() {
        // Once each time the chat box is made or comes back to the front, right before it subscribes.
        patcher.patch(
            AutocompleteViewModel::class.java.getDeclaredMethod("observeEvents"),
            Hook { call ->
                @Suppress("UNCHECKED_CAST")
                val events = call.result as? Observable<Event> ?: return@Hook
                val old = (events as? rx.subjects.BehaviorSubject<Event>)?.n0() != null
                // S is skip, y is filter.
                call.result = (if (old) events.S(1) else events).y(object : j0.k.b<Event, Boolean> {
                    override fun call(event: Event?): Boolean = !isAddedPreview(event)
                })
            },
        )
        // Once per file picked or pasted while a command is in the chat box.
        patcher.patch(
            AutocompleteViewModel::class.java.getDeclaredMethod("setAttachment", Attachment::class.java),
            PreHook { call -> choose(call.thisObject as AutocompleteViewModel, call.args[0] as Attachment<*>) },
        )
    }

    private fun isAddedPreview(event: Event?): Boolean {
        val file = added?.get() ?: return false
        if (event !is Event.PreviewAttachment || event.attachment !== file) return false
        added = null
        return true
    }

    private fun choose(model: AutocompleteViewModel, file: Attachment<*>) {
        added = null
        val input = (lastInput.get(model) as? InputSelectionModel.CommandInputSelectionModel)?.inputModel ?: return
        val written = input.inputCommandOptionsRanges.keys
        val current = selected.get(model) as ApplicationCommandOption?
        if (current != null && current in written) return
        val filled = model.commandAttachments
        val options = input.inputCommandContext.selectedCommand?.options ?: return
        var best: ApplicationCommandOption? = null
        for (option in options) {
            if (option.type != ApplicationCommandType.ATTACHMENT || filled.containsKey(option)) continue
            if (option in written) {
                best = option
                break
            }
            if (best == null) best = option
        }
        if (best == null) return
        selected.set(model, best)
        if (best !in written) added = WeakReference(file)
    }
}
