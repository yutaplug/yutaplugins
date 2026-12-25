package com.github.yutaplug.fixes.embedmentions

import android.content.Context
import com.aliucord.patcher.PreHook
import com.discord.stores.StoreStream
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemEmbed
import com.discord.widgets.chat.list.entries.EmbedEntry
import com.github.yutaplug.fixes.Fix

/**
 * Discord draws an embed twice each time its row is set up, which any change to the message does (a reaction, an
 * edit): first without the names of what it mentions, then again once those were looked up on another thread. In
 * between, its mentions say "deleted-role", "invalid-user" and "deleted-channel".
 *
 * The first draw gets the names too: they're in Discord's stores already.
 */
internal class EmbedMentionsFix :
    Fix(
        "EmbedMentions",
        "Flickering mentions in embeds",
        "Roles, people and channels mentioned in an embed no longer turn into \"deleted-role\", \"invalid-user\" or " +
            "\"deleted-channel\" for a moment, like when you react to the message.",
    ) {
    override fun start(context: Context) {
        val names = Map::class.java
        // The first draw's model is the only one made without names.
        patcher.patch(
            WidgetChatListAdapterItemEmbed.Model::class.java.getDeclaredConstructor(
                EmbedEntry::class.java,
                Collection::class.java,
                List::class.java,
                names,
                names,
                names,
                java.lang.Long.TYPE,
            ),
            PreHook { call ->
                val args = call.args
                if (args[CHANNELS] != null && args[USERS] != null && args[ROLES] != null) return@PreHook
                val guild = (args[0] as EmbedEntry).guildId
                if (args[CHANNELS] == null) args[CHANNELS] = StoreNames { id -> StoreStream.getChannels().channelNames[id] }
                if (args[USERS] == null) args[USERS] = StoreNames { id -> userName(guild, id) }
                if (args[ROLES] == null) args[ROLES] = StoreNames { id -> StoreStream.getGuilds().roles[guild]?.get(id) }
            },
        )
    }

    override fun stop(context: Context) {}

    /** The same name as in the second draw: the server nickname, or else the username. */
    private fun userName(guild: Long, id: Long): String? =
        StoreStream.getGuilds().members[guild]?.get(id)?.nick ?: StoreStream.getUsers().users[id]?.username

    private companion object {
        const val CHANNELS = 3
        const val USERS = 4
        const val ROLES = 5
    }
}
