package com.github.yutaplug.fixes.editdraft

import android.content.Context
import com.discord.stores.StoreStream
import com.discord.widgets.chat.input.ChatInputViewModel
import com.discord.widgets.chat.input.MessageDraftsRepo
import com.discord.widgets.chat.input.WidgetChatInput
import com.github.yutaplug.fixes.Fix
import de.robv.android.xposed.XC_MethodHook

/**
 * Editing a message puts its text in the chat box, over whatever you were typing, and empties it afterwards. Discord
 * does both with one event ([ChatInputViewModel.Event.SetChatText]), which nothing else sends, so what was typed is
 * remembered at the first and put back after the second ([KeptDraft]).
 *
 * The hook is on the function reference the chat box listens to its events with: they're rare (a refused message, an
 * edit), and it isn't called as you type.
 */
internal class EditDraftFix :
    Fix(
        "EditDraft",
        "Typed text when editing",
        "Editing a message no longer deletes what you were typing: it's back in the chat box once you send or cancel " +
            "the edit.",
    ) {
    private val draft = KeptDraft { channel, text ->
        MessageDraftsRepo.Provider.INSTANCE.get().setTextChannelInput(channel, text)
    }

    override fun start(context: Context) {
        val listener = Class.forName(WidgetChatInput::class.java.name + "\$onViewBoundOrOnResume\$2")
        patcher.patch(
            listener.getDeclaredMethod("invoke", Any::class.java),
            object : XC_MethodHook() {
                override fun beforeHookedMethod(call: MethodHookParam) {
                    if (call.args[0] !is ChatInputViewModel.Event.SetChatText) return
                    try {
                        val edited = StoreStream.getChat().editingMessage?.message ?: return
                        val box = boxOf(call.thisObject) ?: return
                        draft.editStarts(edited.id, box.channelId, box.text)
                    } catch (e: Throwable) {
                        logger.error("Couldn't keep the typed text", e)
                    }
                }

                override fun afterHookedMethod(call: MethodHookParam) {
                    if (call.args[0] !is ChatInputViewModel.Event.SetChatText) return
                    try {
                        if (StoreStream.getChat().editingMessage != null) return
                        val box = boxOf(call.thisObject) ?: return
                        val typed = draft.editEnds(box.channelId) ?: return
                        // Null leaves the keyboard as it is.
                        WidgetChatInput.`access$getFlexInputViewModel$p`(inputOf(call.thisObject))
                            .onInputTextChanged(typed, null)
                    } catch (e: Throwable) {
                        logger.error("Couldn't put the typed text back", e)
                    }
                }
            },
        )
    }

    private fun inputOf(listener: Any) = (listener as d0.z.d.d).receiver as WidgetChatInput

    private fun boxOf(listener: Any) = WidgetChatInput.`access$getChatInputEditTextHolder$p`(inputOf(listener))

    override fun stop(context: Context) = draft.forget()
}
