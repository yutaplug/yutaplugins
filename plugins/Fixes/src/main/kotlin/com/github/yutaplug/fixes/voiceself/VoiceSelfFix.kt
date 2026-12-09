package com.github.yutaplug.fixes.voiceself

import android.content.Context
import android.view.View
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.api.channel.Channel
import com.discord.api.guild.Guild
import com.discord.api.voice.state.VoiceState
import com.discord.models.domain.ModelPayload
import com.discord.stores.StoreStream
import com.discord.stores.StoreVoiceParticipants
import com.discord.stores.StoreVoiceStates
import com.discord.utilities.mg_recycler.MGRecyclerDataPayload
import com.discord.widgets.channels.list.WidgetChannelsListAdapter
import com.discord.widgets.channels.list.items.ChannelListItem
import com.discord.widgets.channels.list.items.ChannelListItemVoiceUser
import com.discord.widgets.voice.fullscreen.ParticipantsListItemGenerator
import com.discord.widgets.voice.sheet.CallParticipantsAdapter
import com.github.yutaplug.fixes.Fix

/**
 * Discord 126.21 hides you from voice channels when you're in one on another device: StoreVoiceStates'
 * updateVoiceState drops (and removes) any voice state that is yours (`myUserId`) but from a different gateway
 * session. Current Discord shows you there, greyed out.
 *
 * The filter is the only use of `myUserId`, so this clears it once the session opens, and re-adds each server's voice
 * states (READY's were already filtered) through the public handleGuildAdd. That filter also kept call screens from
 * thinking this device is in the call, since CallModel.isConnected looks for your own participant's voice state; so
 * the participant built for you gets no voice state when it's from another session, as before. The voice sheet only
 * lists participants with a voice state, so you're added to its list here, and your rows there and in the channel
 * list are greyed out.
 */
internal class VoiceSelfFix :
    Fix(
        "VoiceOtherDevice",
        "Yourself in voice channels",
        "Shows you, greyed out, in a voice channel's member list and its voice sheet when you're in it on another " +
            "device, like newer Discord.",
        // The voice states come with the session, so it takes effect from the next connection.
        requiresRestart = true,
    ) {
    /** The voice sheet rows of you on another device this added; weak, so they go with the lists. */
    private val added = java.util.Collections.synchronizedSet(
        java.util.Collections.newSetFromMap(java.util.WeakHashMap<CallParticipantsAdapter.ListItem.VoiceUser, Boolean>()),
    )

    private val sessionField by lazy {
        StoreVoiceStates::class.java.getDeclaredField("sessionId").apply { isAccessible = true }
    }

    override fun start(context: Context) {
        val myUserId = StoreVoiceStates::class.java.getDeclaredField("myUserId").apply { isAccessible = true }

        patcher.patch(
            StoreVoiceStates::class.java.getDeclaredMethod("handleConnectionOpen", ModelPayload::class.java),
            Hook { param ->
                val store = param.thisObject as StoreVoiceStates
                myUserId.set(store, null)
                val guilds: List<Guild>? = (param.args[0] as ModelPayload).guilds
                guilds?.forEach { store.handleGuildAdd(it) }
            },
        )

        patcher.patch(
            StoreVoiceParticipants.VoiceUser::class.java.declaredConstructors.first { it.parameterTypes.size == 11 },
            PreHook { param ->
                val isMe = param.args[4] as? Boolean ?: return@PreHook
                val state = param.args[1] as? VoiceState ?: return@PreHook
                if (!isMe) return@PreHook
                if (isElsewhere(state)) param.args[1] = null
            },
        )

        // The channel list: your row under the channel, greyed out when it's another device's.
        patcher.patch(
            WidgetChannelsListAdapter.ItemVoiceUser::class.java.getDeclaredMethod(
                "onConfigure",
                Integer.TYPE,
                ChannelListItem::class.java,
            ),
            Hook { call ->
                val item = call.args[1] as? ChannelListItemVoiceUser ?: return@Hook
                val row = (call.thisObject as WidgetChannelsListAdapter.ItemVoiceUser).itemView
                val elsewhere = item.user.id == myId() && isElsewhere(item.voiceState)
                grey(row, elsewhere)
            },
        )

        // The voice sheet's list: add you when you're in its channel on another device.
        patcher.patch(
            ParticipantsListItemGenerator.Companion::class.java.getDeclaredMethod(
                "createConnectedListItems",
                Map::class.java,
                String::class.java,
                Channel::class.java,
                com.discord.widgets.voice.model.CallModel::class.java,
                List::class.java,
                Map::class.java,
            ),
            Hook { call ->
                @Suppress("UNCHECKED_CAST")
                val items = call.result as? MutableList<CallParticipantsAdapter.ListItem> ?: return@Hook
                val participants = call.args[0] as? Map<*, *> ?: return@Hook
                val channel = call.args[2] as Channel
                val me = participants.values.firstOrNull {
                    it is StoreVoiceParticipants.VoiceUser && it.isMe
                } as? StoreVoiceParticipants.VoiceUser ?: return@Hook
                if (me.isConnected || !inChannelElsewhere(channel)) return@Hook
                if (items.any { it is CallParticipantsAdapter.ListItem.VoiceUser && it.participant.isMe }) return@Hook
                // After the other people, before the Invite row.
                var at = items.size
                if (at > 0 && items[at - 1] is CallParticipantsAdapter.ListItem.Invite) at--
                val row = CallParticipantsAdapter.ListItem.VoiceUser(me, false, false)
                added.add(row)
                items.add(at, row)
            },
        )

        patcher.patch(
            CallParticipantsAdapter.ViewHolderUser::class.java.getDeclaredMethod(
                "onConfigure",
                Integer.TYPE,
                MGRecyclerDataPayload::class.java,
            ),
            Hook { call ->
                val item = call.args[1] as? CallParticipantsAdapter.ListItem.VoiceUser ?: return@Hook
                val row = (call.thisObject as CallParticipantsAdapter.ViewHolderUser).itemView
                grey(row, item in added)
            },
        )
    }

    private fun myId(): Long = StoreStream.getUsers().me?.id ?: 0L

    /** Whether a voice state of yours is another device's. */
    private fun isElsewhere(state: VoiceState?): Boolean {
        if (state == null) return false
        val mine = sessionField.get(StoreStream.getVoiceStates()) as? String ?: return false
        return state.k() != mine
    }

    /** Whether you're in [channel] on another device. */
    private fun inChannelElsewhere(channel: Channel): Boolean {
        val myId = myId()
        if (myId == 0L) return false
        val state = StoreStream.getVoiceStates().get()[channel.i()]?.get(myId) ?: return false
        return state.a() == channel.k() && isElsewhere(state)
    }

    /** Greys a reused row out, or gives it back its look. */
    private fun grey(row: View, on: Boolean) {
        val alpha = if (on) GREYED else 1f
        if (row.alpha != alpha) row.alpha = alpha
    }

    override fun stop(context: Context) {
        added.clear()
        patcher.unpatchAll()
    }

    private companion object {
        /** How faded a row of yours from another device is. */
        const val GREYED = 0.5f
    }
}
