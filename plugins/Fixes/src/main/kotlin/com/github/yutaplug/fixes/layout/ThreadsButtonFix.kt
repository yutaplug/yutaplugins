package com.github.yutaplug.fixes.layout

import android.content.Context
import com.aliucord.patcher.PreHook
import com.discord.widgets.home.WidgetHomeModel
import com.github.yutaplug.fixes.Fix

/**
 * The threads button above a chat, also in channels without active threads. Discord decides where the button goes as it
 * sets the bar's buttons up, from the number of threads among other things, so it's told there's one. The number next
 * to the button is set later, from the real count, and Discord already leaves a zero out.
 */
internal class ThreadsButtonFix :
    Fix(
        "ThreadsButton",
        "Always show the threads button",
        "Keeps the threads button in the bar above a chat when the channel has no active threads, without a number " +
            "next to it. Tap it to see the archived ones or start a new one.",
    ) {
    override fun start(context: Context) {
        val setUp = Class.forName("com.discord.widgets.home.WidgetHomeHeaderManager\$getOnConfigureAction\$1")
        val model = setUp.getDeclaredField("\$this_getOnConfigureAction").apply { isAccessible = true }
        patcher.patch(
            setUp.getDeclaredMethod("call", Any::class.java),
            PreHook { call ->
                val real = model.get(call.thisObject) as WidgetHomeModel
                if (real.threadCount > 0) return@PreHook
                model.set(
                    call.thisObject,
                    real.copy(
                        real.selectedChannel,
                        real.selectedVoiceChannel,
                        real.parentChannel,
                        real.dmPresence,
                        real.unreadCount,
                        real.isFriend,
                        real.isCallConnected,
                        real.nsfwAllowed,
                        1,
                        real.threadExperimentEnabled,
                    ),
                )
            },
        )
    }

    override fun stop(context: Context) {}
}
