package com.github.yutaplug.fixes.clonechannel

import android.content.Context
import android.text.InputFilter
import android.text.InputType
import android.view.View
import androidx.fragment.app.FragmentActivity
import com.aliucord.Http
import com.aliucord.Utils
import com.aliucord.fragments.ConfirmDialog
import com.aliucord.fragments.InputDialog
import com.aliucord.patcher.Hook
import com.discord.api.channel.Channel
import com.discord.api.guild.GuildFeature
import com.discord.models.guild.Guild
import com.discord.stores.StoreStream
import com.discord.utilities.guilds.GuildUtilsKt
import com.discord.widgets.channels.list.WidgetChannelsListAdapter
import com.discord.widgets.channels.list.WidgetChannelsListItemChannelActions
import com.discord.widgets.channels.list.items.ChannelListItem
import com.discord.widgets.channels.list.items.ChannelListItemVoiceChannel
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.channellist.ChannelListParts
import org.json.JSONArray
import org.json.JSONObject

/**
 * Desktop Discord's Clone Channel, for any channel you can see: a row in its sheet when you can make channels in its
 * server or another one. It asks where to and for the new channel's name, reads the channel as Discord has it now
 * (126.21's own model leaves newer fields out) and makes one with the same settings.
 */
internal class CloneChannelFix :
    Fix(
        "CloneChannels",
        "Clone channel",
        "Adds Clone Channel to the menu that opens when you hold a channel. Any channel you can see can be cloned, into " +
            "its own server or another one where you can manage channels. The copy has the same topic, permissions and " +
            "other settings, without the messages. Holding a voice channel opens that menu too, instead of its settings.",
    ) {
    private val rowId = View.generateViewId()

    override fun start(context: Context) {
        patcher.patch(
            WidgetChannelsListItemChannelActions::class.java.getDeclaredMethod(
                "configureUI",
                WidgetChannelsListItemChannelActions.Model::class.java,
            ),
            Hook { call ->
                val sheet = call.thisObject as WidgetChannelsListItemChannelActions
                val channel = (call.args[0] as WidgetChannelsListItemChannelActions.Model).channel
                val row = ChannelListParts.sheetRow(sheet, rowId, Utils.getResId("action_channel_settings", "id")) ?: return@Hook
                val targets = targetsFor(channel)
                if (targets.isEmpty()) {
                    row.visibility = View.GONE
                    return@Hook
                }
                row.visibility = View.VISIBLE
                ChannelListParts.label(row, "Clone Channel", "ic_copy_24dp")
                row.setOnClickListener {
                    val activity = sheet.activity ?: return@setOnClickListener
                    sheet.dismiss()
                    pickServer(activity, channel, targets)
                }
            },
        )
        // Holding a voice channel goes straight to its settings in 126.21 (or does nothing if you can't manage it); the
        // sheet has those too (Edit Channel).
        patcher.patch(
            WidgetChannelsListAdapter.ItemChannelVoice::class.java.getDeclaredMethod(
                "onConfigure",
                Integer.TYPE,
                ChannelListItem::class.java,
            ),
            Hook { call ->
                val channel = (call.args[1] as? ChannelListItemVoiceChannel)?.channel ?: return@Hook
                (call.thisObject as WidgetChannelsListAdapter.ItemChannelVoice).itemView.setOnLongClickListener { view ->
                    if (!canManage(channel) && targetsFor(channel).isEmpty()) return@setOnLongClickListener true
                    val activity = ChannelListParts.activityOf(view.context) ?: return@setOnLongClickListener false
                    WidgetChannelsListItemChannelActions.show(activity.supportFragmentManager, channel.k())
                    true
                }
            },
        )
    }

    override fun stop(context: Context) {}

    private fun canManage(channel: Channel) =
        (StoreStream.getPermissions().permissionsByChannel[channel.k()] ?: 0L) and MANAGE_CHANNELS != 0L

    /** The servers [channel] can be cloned into: its own first, then the others by name. */
    private fun targetsFor(channel: Channel): List<Guild> {
        val home = channel.i()
        if (home == 0L || channel.D() !in CLONEABLE) return emptyList()
        val permissions = StoreStream.getPermissions()
        val guilds = StoreStream.getGuilds().guilds
        val others = ArrayList<Guild>()
        for ((guildId, allowed) in permissions.guildPermissions) {
            if (guildId == home || allowed and MANAGE_CHANNELS == 0L) continue
            val guild = guilds[guildId] ?: continue
            if (GuildFeature.HUB !in guild.features) others.add(guild)
        }
        others.sortBy { it.name.lowercase() }
        // In its own server it goes in the same category, which can allow more or less than the server.
        val category = if (channel.u() != 0L) permissions.permissionsByChannel[channel.u()] else null
        val here = category ?: permissions.guildPermissions[home] ?: 0L
        val own = guilds[home]
        if (own != null && here and MANAGE_CHANNELS != 0L) others.add(0, own)
        return others
    }

    private fun pickServer(activity: FragmentActivity, channel: Channel, targets: List<Guild>) {
        if (targets.size == 1) {
            askName(activity, channel, targets[0])
            return
        }
        ServerRows.show(
            activity.supportFragmentManager,
            "Clone into",
            targets,
            { if (it.id == channel.i()) "${it.name} (this server)" else it.name },
        ) { askName(activity, channel, it) }
    }

    private fun askName(activity: FragmentActivity, channel: Channel, target: Guild) {
        val name = channel.p() ?: ""
        val what = if (target.id == channel.i()) {
            "Makes a new channel with the settings of $name: the same permissions, topic and category. Messages aren't copied."
        } else {
            "Makes a new channel in ${target.name} with the settings of $name. It's made outside of any category, and of the " +
                "permissions only those for @everyone are kept, since the roles aren't in that server. Messages aren't copied."
        }
        val dialog = InputDialog()
            .setTitle("Clone Channel")
            .setDescription(what)
            .setPlaceholderText("New channel's name")
            .setInputType(InputType.TYPE_CLASS_TEXT)
        dialog.setOnOkListener {
            val typed = dialog.input.trim()
            if (typed.isEmpty()) {
                Utils.showToast("Enter a name for the new channel")
                return@setOnOkListener
            }
            dialog.dismiss()
            Utils.threadPool.execute { clone(channel.k(), typed, target) }
        }
        dialog.setOnDialogShownListener {
            dialog.inputLayout.editText?.apply {
                filters = arrayOf(InputFilter.LengthFilter(MAX_NAME))
                setText(name)
                setSelection(text.length)
            }
            dialog.okButton.text = "Clone"
        }
        dialog.show(activity.supportFragmentManager, "FixesCloneChannel")
    }

    private fun clone(channelId: Long, name: String, target: Guild) {
        try {
            val source = JSONObject(send("/channels/$channelId", "GET", null))
            send("/guilds/${target.id}/channels", "POST", copyOf(source, target).put("name", name))
            Utils.showToast(if (source.optString("guild_id") == target.id.toString()) "Cloned as $name" else "Cloned into ${target.name}")
        } catch (e: Refused) {
            logger.warn("Couldn't clone channel $channelId: HTTP ${e.status} ${e.body}")
            Utils.mainThread.post { explain(e) }
        } catch (e: Throwable) {
            logger.error("Couldn't clone channel $channelId", e)
            Utils.showToast("Couldn't clone the channel. Check your connection and try again.")
        }
    }

    /** The body that makes a channel like [source] in [target]. */
    private fun copyOf(source: JSONObject, target: Guild): JSONObject {
        val body = JSONObject()
        // The same position as the original: Discord puts the newer of two right after the older.
        for (field in FIELDS) if (source.has(field) && !source.isNull(field)) body.put(field, source.get(field))
        // A channel can keep a higher bitrate than its server may still set, after losing boosts.
        val elsewhere = source.optString("guild_id") != target.id.toString()
        if (elsewhere) fitElsewhere(body, source, target)
        if (body.optInt("type") == VOICE && body.has("bitrate")) {
            body.put("bitrate", Math.min(body.getInt("bitrate"), GuildUtilsKt.getMaxVoiceBitrateKbps(target, null) * 1000))
        }
        // Forum tags get new ids.
        val tags = source.optJSONArray("available_tags")
        if (tags != null && tags.length() > 0) {
            val copies = JSONArray()
            var i = 0
            while (i < tags.length()) {
                val tag = JSONObject(tags.getJSONObject(i++).toString())
                tag.remove("id")
                if (elsewhere && !tag.isNull("emoji_id")) tag.remove("emoji_id")
                copies.put(tag)
            }
            body.put("available_tags", copies)
        }
        return body
    }

    /** Changes [body] to what another server can take: it has none of the roles, members, categories and emojis. */
    private fun fitElsewhere(body: JSONObject, source: JSONObject, target: Guild) {
        body.remove("parent_id")
        body.remove("position")
        val emoji = source.optJSONObject("default_reaction_emoji")
        if (emoji != null && !emoji.isNull("emoji_id")) body.remove("default_reaction_emoji")
        // @everyone is the role with the server's own id.
        val kept = JSONArray()
        val overwrites = source.optJSONArray("permission_overwrites")
        var i = 0
        while (overwrites != null && i < overwrites.length()) {
            val overwrite = overwrites.getJSONObject(i++)
            if (overwrite.optString("id") != source.optString("guild_id")) continue
            kept.put(JSONObject(overwrite.toString()).put("id", target.id.toString()))
        }
        body.put("permission_overwrites", kept)
        // Only community servers have announcement and stage channels: elsewhere they're plain text and voice ones.
        if (GuildFeature.COMMUNITY in target.features) return
        when (body.optInt("type")) {
            ANNOUNCEMENT -> body.put("type", TEXT)
            STAGE -> {
                body.put("type", VOICE)
                body.remove("topic")
                body.remove("user_limit")
            }
        }
    }

    private class Refused(val status: Int, val body: String) : Exception()

    private fun send(route: String, method: String, body: JSONObject?): String =
        Http.Request.newDiscordRNRequest(route, method).use { request ->
            request.setRequestTimeout(20_000)
            val response = if (body == null) {
                request.execute()
            } else {
                request.setHeader("Content-Type", "application/json")
                request.executeWithBody(body.toString())
            }
            if (response.ok()) return response.text()
            val error = try {
                request.conn.errorStream?.use { String(it.readBytes()) } ?: ""
            } catch (_: Throwable) {
                ""
            }
            throw Refused(response.statusCode, error)
        }

    private fun explain(refused: Refused) {
        val error = try {
            JSONObject(refused.body)
        } catch (_: Throwable) {
            JSONObject()
        }
        val reason = when {
            error.optInt("code") == MISSING_ACCESS -> "You don't have access to this channel."
            error.optInt("code") == MISSING_PERMISSIONS ->
                "Discord doesn't let you set permissions you don't have yourself in the server you're cloning into, and this " +
                    "channel has some of those. Someone with more permissions there, like the owner, can clone it."
            error.optInt("code") == TOO_MANY_CHANNELS -> "This server has the most channels it can have."
            else -> error.optString("message").ifEmpty { "Discord answered with error ${refused.status}." }
        }
        val activity = Utils.appActivity
        if (activity.isFinishing || activity.supportFragmentManager.isStateSaved) {
            Utils.showToast("Couldn't clone the channel. $reason", true)
            return
        }
        val dialog = ConfirmDialog().setTitle("Couldn't clone the channel").setDescription(reason)
        dialog.setOnOkListener { dialog.dismiss() }
        dialog.show(activity.supportFragmentManager, "FixesCloneChannelError")
    }

    private companion object {
        const val MANAGE_CHANNELS = 1L shl 4
        const val MAX_NAME = 100
        const val TEXT = 0
        const val VOICE = 2
        const val ANNOUNCEMENT = 5
        const val STAGE = 13
        const val MISSING_ACCESS = 50001
        const val MISSING_PERMISSIONS = 50013
        const val TOO_MANY_CHANNELS = 30013

        /** Text, voice, announcement, stage, forum and media channels. */
        val CLONEABLE = setOf(0, 2, 5, 13, 15, 16)

        /** What Create Guild Channel takes and a channel has, besides its name and tags. */
        val FIELDS = arrayOf(
            "type", "position", "topic", "nsfw", "rate_limit_per_user", "bitrate", "user_limit", "permission_overwrites",
            "parent_id", "rtc_region", "video_quality_mode", "default_auto_archive_duration",
            "default_thread_rate_limit_per_user", "default_reaction_emoji", "default_forum_layout", "default_sort_order",
            "default_tag_setting",
        )
    }
}
