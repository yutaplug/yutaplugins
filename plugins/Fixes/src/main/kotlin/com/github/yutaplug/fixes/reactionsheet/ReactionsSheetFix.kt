package com.github.yutaplug.fixes.reactionsheet

import android.content.Context
import com.aliucord.Utils
import com.aliucord.patcher.PreHook
import com.discord.api.message.reaction.MessageReaction
import com.discord.widgets.chat.managereactions.WidgetManageReactions
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.github.yutaplug.fixes.superreactions.BurstLook

/**
 * Opens a message's reactions (long-press a reaction, or Reactions in the message menu) in a bottom sheet instead of
 * Discord's full screen: [ReactionsSheet], with super reactions in tabs of their own and tappable profiles.
 */
internal class ReactionsSheetFix :
    Fix(
        "ReactionsSheet",
        "Reactions sheet",
        "Shows who reacted to a message in a bottom sheet instead of a full screen: super reactions get tabs of their " +
            "own, and tapping someone opens their profile.",
    ) {
    private val tallOption = FixOption(
        "reactionsSheetTall",
        "Taller sheet",
        "Like in newer Discord, the sheet always covers at least half of the screen, also when only a few people reacted.",
        false,
    )

    override val fixOptions get() = listOf(tallOption)

    /** Read each time the sheet opens. */
    override fun onOptionChanged(option: FixOption) {}

    override fun start(context: Context) {
        patcher.patch(
            WidgetManageReactions.Companion::class.java.getDeclaredMethod(
                "create",
                java.lang.Long.TYPE,
                java.lang.Long.TYPE,
                Context::class.java,
                MessageReaction::class.java,
            ),
            PreHook { call ->
                try {
                    val activity = ChannelListParts.activityOf(call.args[2] as Context) ?: Utils.appActivity
                    val reaction = call.args[3] as MessageReaction?
                    ReactionsSheet(
                        call.args[0] as Long,
                        call.args[1] as Long,
                        reaction?.b()?.c(),
                        BurstLook.isChip(reaction),
                        isOptionOn(tallOption),
                    ).show(activity.supportFragmentManager, "FixesReactionsSheet")
                    call.result = null
                } catch (e: Throwable) {
                    // Discord's own screen opens instead.
                    logger.error("Couldn't open the reactions sheet", e)
                }
            },
        )
    }

    override fun stop(context: Context) {}

    override val enabledByDefault get() = true

    override val alsoReplaces get() = listOf("OpenProfileInReactions")
}
