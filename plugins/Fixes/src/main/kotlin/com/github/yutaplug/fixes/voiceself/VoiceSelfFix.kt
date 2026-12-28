package com.github.yutaplug.fixes.voiceself

import android.content.Context
import android.view.View
import com.aliucord.Utils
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
import com.github.yutaplug.fixes.FixOption
import java.util.Collections
import java.util.WeakHashMap

/**
 * Discord 126.21 hides you from voice channels when you're in one on another device: StoreVoiceStates'
 * updateVoiceState drops (and removes) any voice state that is yours (`myUserId`) but from a different gateway
 * session. Current Discord shows you there, greyed out.
 *
 * The filter is the only use of `myUserId`, so this clears it once the session opens, and re-adds each server's voice
 * states (READY's were already filtered) through the public handleGuildAdd. That filter also kept call screens from
 * thinking this device is in the call, since CallModel.isConnected looks for your own participant's voice state; so
 * the participant built for you gets no voice state when it's from another session, as before. The voice sheet only
 * lists participants with a voice state, so you're added to its list here ([SelfRow] fills that row in), and your rows
 * there and in the channel list are greyed out, unless that's turned off.
 */
internal class VoiceSelfFix :
    Fix(
        "VoiceOtherDevice",
        "Yourself in voice channels",
        "Shows you in a voice channel's member list and its voice sheet when you're in it on another device, like " +
            "newer Discord.",
        // The voice states come with the session, so it takes effect from the next connection.
        requiresRestart = true,
    ) {
    private val greyedOption = FixOption(
        "voiceSelfGreyed",
        "Grey yourself out",
        "Fades your row, to show that you're in the channel on another device.",
        true,
    )

    override val fixOptions get() = listOf(greyedOption)

    /** The voice sheet rows of you on another device this added, with their channel; weak, so they go with the lists. */
    private val added = Collections.synchronizedMap(WeakHashMap<CallParticipantsAdapter.ListItem.VoiceUser, Long>())

    /** The views showing you on another device, to follow the option. Main thread only. */
    private val myRows = Collections.newSetFromMap(WeakHashMap<View, Boolean>())

    private var selfRow: SelfRow? = null

    private val sessionField by lazy {
        StoreVoiceStates::class.java.getDeclaredField("sessionId").apply { isAccessible = true }
    }

    override fun start(context: Context) {
        val myUserId = StoreVoiceStates::class.java.getDeclaredField("myUserId").apply { isAccessible = true }
        selfRow = SelfRow(logger, ::myStateIn).also { it.start() }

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
                if (me.isConnected || myStateIn(channel.k()) == null) return@Hook
                if (items.any { it is CallParticipantsAdapter.ListItem.VoiceUser && it.participant.isMe }) return@Hook
                // After the other people, before the Invite row.
                var at = items.size
                if (at > 0 && items[at - 1] is CallParticipantsAdapter.ListItem.Invite) at--
                val row = CallParticipantsAdapter.ListItem.VoiceUser(me, false, false)
                added[row] = channel.k()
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
                val channelId = if (item.participant.isMe) added[item] else null
                grey(row, channelId != null)
                if (channelId != null) selfRow?.show(row, channelId) else selfRow?.leave(row)
            },
        )
    }

    override fun onOptionChanged(option: FixOption) {
        Utils.mainThread.post { for (row in ArrayList(myRows)) grey(row, true) }
    }

    private fun myId(): Long = StoreStream.getUsers().me?.id ?: 0L

    /** Whether a voice state of yours is another device's. */
    private fun isElsewhere(state: VoiceState?): Boolean {
        if (state == null) return false
        val mine = sessionField.get(StoreStream.getVoiceStates()) as? String ?: return false
        return state.k() != mine
    }

    /** Your voice state in this channel, when you're in it on another device. */
    private fun myStateIn(channelId: Long): VoiceState? {
        val myId = myId()
        if (myId == 0L) return null
        val guildId = StoreStream.getChannels().getChannel(channelId)?.i() ?: return null
        val state = StoreStream.getVoiceStates().get()[guildId]?.get(myId) ?: return null
        return if (state.a() == channelId && isElsewhere(state)) state else null
    }

    /** Greys a reused row out when it's yours from another device, or gives it back its look. */
    private fun grey(row: View, elsewhere: Boolean) {
        if (elsewhere) myRows.add(row) else myRows.remove(row)
        val alpha = if (elsewhere && isOptionOn(greyedOption)) GREYED else 1f
        if (row.alpha != alpha) row.alpha = alpha
    }

    override fun stop(context: Context) {
        selfRow?.stop()
        selfRow = null
        added.clear()
        patcher.unpatchAll()
    }

    private companion object {
        /** How faded a row of yours from another device is. */
        const val GREYED = 0.5f
    }
}
