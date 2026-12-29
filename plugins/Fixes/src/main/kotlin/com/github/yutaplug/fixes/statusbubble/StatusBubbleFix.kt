package com.github.yutaplug.fixes.statusbubble

import android.content.Context
import android.view.View
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.widgets.user.profile.UserProfileHeaderView
import com.discord.widgets.user.profile.UserProfileHeaderViewModel
import com.github.yutaplug.fixes.Fix
import java.util.Collections
import java.util.WeakHashMap

/**
 * Newer Discord's bubble with your custom status, next to your avatar on the settings screen ([StatusBubble]). It takes
 * the place of the status under your name there, and opens Discord's own custom status screen. Filled in whenever
 * Discord sets the header up, which it also does when your status changes. Modern profiles has it on profiles.
 */
internal class StatusBubbleFix :
    Fix(
        "StatusBubble",
        "Status bubble in settings",
        "Your custom status is in a bubble next to your avatar in the settings, like in newer Discord. Tap it to set or " +
            "change your status.",
    ) {
    private val headerId by lazy { Utils.getResId("user_settings_profile_header_view", "id") }

    /** The headers with a bubble. */
    private val headers: MutableSet<View> = Collections.newSetFromMap(WeakHashMap())

    override fun start(context: Context) {
        patcher.patch(
            UserProfileHeaderView::class.java
                .getDeclaredMethod("updateViewState", UserProfileHeaderViewModel.ViewState.Loaded::class.java),
            Hook { call ->
                val header = call.thisObject as UserProfileHeaderView
                if (header.id != headerId) return@Hook
                val state = call.args[0] as UserProfileHeaderViewModel.ViewState.Loaded
                // The page that edits your profile has a header with the same id.
                if (state.editable) return@Hook
                try {
                    show(header, state)
                } catch (e: Throwable) {
                    logger.error("Couldn't show the status bubble", e)
                }
            },
        )
    }

    override fun stop(context: Context) {
        for (header in ArrayList(headers)) StatusBubble.removeFrom(header)
        headers.clear()
    }

    /** After Card colors changed. */
    fun recolor() {
        for (header in ArrayList(headers)) StatusBubble.of(header)?.recolor()
    }

    private fun show(header: UserProfileHeaderView, state: UserProfileHeaderViewModel.ViewState.Loaded) {
        val bubble = StatusBubble.of(header) ?: StatusBubble.addTo(header, "toolbarColor") ?: return
        if (headers.add(header)) bubble.editOnTap(logger)
        if (!bubble.show(header, state)) bubble.showPrompt(plugin)
        bubble.makeRoomForBadges(header)
    }
}
