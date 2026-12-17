package com.github.yutaplug.fixes.replykeyboard

import android.content.Context
import android.view.View
import com.aliucord.patcher.Hook
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.messagegestures.QuickActions

/**
 * Opens the keyboard when you start a reply: from the message menu's Reply, whose click is hooked here, and from the
 * gestures that reply (Swipe to reply, Tap tap), which ask [isOn] in [QuickActions.reply].
 */
internal class ReplyKeyboardFix :
    Fix(
        "ReplyKeyboard",
        "Open the keyboard when replying",
        "Replying to a message opens the keyboard, so you can start typing right away. Works with Swipe to reply too.",
    ) {
    override fun start(context: Context) {
        isOn = true
        // The menu's Reply row.
        patcher.patch(
            Class.forName("com.discord.widgets.chat.list.actions.WidgetChatListActions\$configureUI\$14")
                .getDeclaredMethod("onClick", View::class.java),
            Hook { QuickActions.openKeyboard(null) },
        )
    }

    override fun stop(context: Context) {
        isOn = false
    }

    companion object {
        @Volatile var isOn = false
            private set
    }
}
