package com.github.yutaplug.fixes.emojimenu

import android.content.Context
import androidx.fragment.app.FragmentActivity
import com.aliucord.patcher.PreHook
import com.discord.utilities.textprocessing.node.EmojiNode
import com.discord.widgets.emoji.WidgetEmojiSheet
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.OpenActivities

/**
 * Tapping an emoji in a message doesn't open its menu: Discord puts it in its queue of notices (`StoreNotices`), next
 * to rating prompts and message popups. The queue waits 50 ms, then the app's navigation, which passes on at most one
 * change every 500 ms, shows it, and only when no other notice is first. Here the tap opens the menu.
 */
internal class EmojiMenuFix :
    Fix(
        "EmojiMenu",
        "Emoji menu",
        "Tapping an emoji in a message opens its menu right away, not up to half a second later or after other popups.",
    ) {
    override fun start(context: Context) {
        patcher.patch(
            WidgetEmojiSheet.Companion::class.java.getDeclaredMethod("enqueueNotice", EmojiNode.EmojiIdAndType::class.java),
            PreHook { call ->
                // Left to Discord's queue when there's no screen to show it on right now.
                val activity = OpenActivities.front() as? FragmentActivity ?: return@PreHook
                val manager = activity.supportFragmentManager
                if (manager.isStateSaved) return@PreHook
                try {
                    (call.thisObject as WidgetEmojiSheet.Companion).show(manager, call.args[0] as EmojiNode.EmojiIdAndType)
                    call.result = null
                } catch (e: Throwable) {
                    logger.error("Couldn't open the emoji menu", e)
                }
            },
        )
    }

    override fun stop(context: Context) {}
}
