package com.github.yutaplug.fixes.copyraw

import android.content.Context
import android.view.View
import com.aliucord.patcher.PreHook
import com.discord.widgets.chat.list.actions.WidgetChatListActions
import com.github.yutaplug.fixes.Fix

/**
 * Discord 126.21's "Copy Text" in a message's menu copies the message as it's drawn: Markdown symbols gone (code
 * fences, `**`, `>`), mentions, channels and custom emojis as their names. Newer Discord copies what was written.
 *
 * The button now copies the message's own content, so pasting it gives back the same formatting, mentions and emojis.
 */
internal class CopyRawFix :
    Fix(
        "CopyWithMarkdown",
        "Copy text",
        "\"Copy Text\" copies messages as they were written, with their Markdown, mentions and emojis, instead of " +
            "the plain text you see.",
    ) {
    override fun start(context: Context) {
        // The Copy Text button's click listener (configureUI's 7th lambda), for chat and pins menus alike.
        val click = Class.forName("com.discord.widgets.chat.list.actions.WidgetChatListActions\$configureUI\$7")
        val menuField = click.getDeclaredField("this\$0").apply { isAccessible = true }
        val modelField = click.getDeclaredField("\$data").apply { isAccessible = true }
        patcher.patch(
            click.getDeclaredMethod("onClick", View::class.java),
            PreHook { call ->
                try {
                    val model = modelField.get(call.thisObject) as WidgetChatListActions.Model
                    val content = model.message.content ?: return@PreHook
                    if (content.isEmpty()) return@PreHook
                    val menu = menuField.get(call.thisObject) as WidgetChatListActions
                    // Discord's own copy, with its "Copied to clipboard" toast.
                    b.a.d.m.c(menu.requireContext(), content, 0, 4)
                    menu.dismiss()
                    call.result = null
                } catch (e: Throwable) {
                    // Discord's own copy then runs.
                    logger.error("Could not copy the message as written", e)
                }
            },
        )
    }

    override fun stop(context: Context) {}
}
