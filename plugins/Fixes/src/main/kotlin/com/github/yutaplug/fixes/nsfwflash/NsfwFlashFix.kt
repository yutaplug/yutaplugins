package com.github.yutaplug.fixes.nsfwflash

import android.content.Context
import com.aliucord.patcher.Hook
import com.discord.api.user.NsfwAllowance
import com.discord.stores.StoreChannelsSelected
import com.discord.stores.StoreStream
import com.discord.widgets.home.WidgetHomeViewModel
import com.github.yutaplug.fixes.Fix

/**
 * Whether the age-restricted warning covers the chat is worked out from the open channel and from whether you agreed to
 * it in the open server. Those two arrive one after the other: going from an age-restricted channel to another server,
 * the old channel is for a moment looked at with the new server, where you never agreed. That showed the warning, which
 * then stays for at least half a second.
 *
 * A channel of another server than the open one is judged by its own server here.
 */
internal class NsfwFlashFix :
    Fix(
        "NsfwFlash",
        "Age-restricted warning flash",
        "Switching between servers no longer shows the age-restricted channel warning for a moment when the channel " +
            "you leave or open is age-restricted and you already agreed to see it.",
    ) {
    override fun start(context: Context) {
        val combine = Class.forName("com.discord.widgets.home.WidgetHomeViewModel\$Companion\$observeStoreState\$1")
        // Runs when the open server, channel or side panel changes. The one returning Object is what's called.
        patcher.patch(
            combine.declaredMethods.first { it.name == "call" && it.returnType == Any::class.java },
            Hook { call ->
                val state = call.result as? WidgetHomeViewModel.StoreState ?: return@Hook
                if (!state.isChannelNsfw || state.nsfwAllowed == NsfwAllowance.DISALLOWED) return@Hook
                val channel = (call.args[CHANNEL] as StoreChannelsSelected.ResolvedSelectedChannel).maybeChannel ?: return@Hook
                val guildId = channel.i()
                if (guildId == state.guildId || !StoreStream.getGuildsNsfw().isGuildNsfwGateAgreed(guildId)) return@Hook
                call.result = WidgetHomeViewModel.StoreState(
                    state.leftPanelState,
                    state.rightPanelState,
                    state.guildInfo,
                    state.me,
                    state.isThreadPeek,
                    state.isInEventsUpsellExperiment,
                    false,
                    state.nsfwAllowed,
                    state.guildId,
                    state.connectedAccountsState,
                )
            },
        )
    }

    override fun stop(context: Context) {}

    private companion object {
        /** Where `call` has the open channel. */
        const val CHANNEL = 4
    }
}
