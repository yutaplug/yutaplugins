package com.github.yutaplug.fixes.securityalerts

import android.content.Context
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.View
import android.widget.TextView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.api.message.embed.MessageEmbed
import com.discord.models.member.GuildMember
import com.discord.models.message.Message
import com.discord.models.user.CoreUser
import com.discord.stores.StoreStream
import com.discord.utilities.color.ColorCompat
import com.discord.utilities.guildautomod.AutoModUtils
import com.discord.utilities.view.text.SimpleDraweeSpanTextView
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemAutoModSystemMessageEmbed
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemSystemMessage
import com.discord.widgets.chat.list.entries.AutoModSystemMessageEmbedEntry
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.discord.widgets.chat.list.entries.MessageEntry
import com.facebook.drawee.span.DraweeSpanStringBuilder
import com.github.yutaplug.fixes.Fix
import java.util.Calendar
import java.util.TimeZone
import java.util.WeakHashMap
import java.util.regex.Pattern

/**
 * A server's security messages, which 126.21 doesn't know (docs.discord.food, message types and AutoMod):
 * - AutoMod's activity alerts (a raid of joins or mentions): type 24 messages like a blocked message, but their embed is
 *   an `auto_moderation_notification`, so 126.21 drew a blocked message card with "null • Rule:". The header says what
 *   was detected and the card lists the details (join attempts, DMs sent, when, how it was resolved);
 * - the security actions messages (types 36 to 39: security actions turned on or off, a raid or false alarm
 *   reported), which 126.21 showed as "Message could not be loaded." with a red cross.
 */
internal class SecurityAlertsFix :
    Fix(
        "SecurityAlerts",
        "Server security alerts",
        "Shows AutoMod's raid alerts (when many people join or mention at once) and the security actions messages " +
            "properly, instead of a blocked message with \"null\" and \"Message could not be loaded.\"",
    ) {
    private val cardViews by lazy {
        arrayOf("chat_list_adapter_item_text_avatar", "footer_text", "blue_shield", "actions_button", "dot_separator", "report_button")
            .map { Utils.getResId(it, "id") }
    }
    private val contentId by lazy { Utils.getResId("message_content", "id") }
    private val usernameId by lazy { Utils.getResId("username", "id") }

    /** Card views this hid on an alert, to show again when the row is reused for a blocked message. */
    private val hidden = WeakHashMap<View, Boolean>()

    override fun start(context: Context) {
        patcher.patch(
            WidgetChatListAdapterItemSystemMessage::class.java.getDeclaredMethod("onConfigure", Int::class.javaPrimitiveType, ChatListEntry::class.java),
            Hook { call ->
                val entry = call.args[1] as? MessageEntry ?: return@Hook
                try {
                    systemRow(call.thisObject as WidgetChatListAdapterItemSystemMessage, entry.message)
                } catch (e: Throwable) {
                    logger.error("Couldn't show a security message", e)
                }
            },
        )
        patcher.patch(
            WidgetChatListAdapterItemAutoModSystemMessageEmbed::class.java.getDeclaredMethod("onConfigure", Int::class.javaPrimitiveType, ChatListEntry::class.java),
            Hook { call ->
                val entry = call.args[1] as? AutoModSystemMessageEmbedEntry ?: return@Hook
                try {
                    card((call.thisObject as WidgetChatListAdapterItemAutoModSystemMessageEmbed).itemView, entry.embed)
                } catch (e: Throwable) {
                    logger.error("Couldn't show an AutoMod alert", e)
                }
            },
        )
    }

    override fun stop(context: Context) {
        for (view in ArrayList(hidden.keys)) view.visibility = View.VISIBLE
        hidden.clear()
    }

    // region system rows

    private fun systemRow(item: WidgetChatListAdapterItemSystemMessage, message: Message) {
        val type = message.type ?: return
        val binding = WidgetChatListAdapterItemSystemMessage.`access$getBinding$p`(item)
        val text = binding.h
        when {
            type == AUTOMOD_ACTION -> {
                val alert = message.embeds?.firstOrNull()?.takeIf { isAlert(it) } ?: return
                // Discord's own "AutoMod SYSTEM has blocked a message.", with what was detected in place of the end.
                val blocked = text.context.getString(Utils.getResId("guild_automod_post_to_channel_header_action_blocked", "string"))
                val shown = text.text ?: return
                val at = shown.toString().indexOf(blocked)
                if (at < 0) return
                val replaced = SpannableStringBuilder(shown)
                replaced.replace(at, at + blocked.length, headline(alert))
                text.text = replaced
            }
            type >= INCIDENT_ENABLED && type <= INCIDENT_FALSE_ALARM -> {
                val guildId = WidgetChatListAdapterItemSystemMessage.`access$getAdapter$p`(item).data.guildId
                text.text = incidentText(text, message, guildId, type)
                val shield = Utils.getResId("ic_blue_moderator_shield", "drawable")
                if (shield != 0) binding.f.setImageResource(shield)
            }
        }
    }

    /** "{author} enabled security actions until {time}." and the others, as newer Discord words them. */
    private fun incidentText(view: TextView, message: Message, guildId: Long, type: Int): CharSequence {
        val built = SpannableStringBuilder()
        val author = message.author
        val member = if (author == null) null else StoreStream.getGuilds().members[guildId]?.get(author.id)
        val name = if (author == null) "Someone" else GuildMember.getNickOrUsername(member, CoreUser(author))
        val headerColor = ColorCompat.getThemedColor(view.context, Utils.getResId("colorHeaderPrimary", "attr"))
        built.append(name)
        built.setSpan(ForegroundColorSpan(GuildMember.getColor(member, headerColor)), 0, name.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        built.setSpan(StyleSpan(Typeface.BOLD), 0, name.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        val guildName = StoreStream.getGuilds().getGuild(guildId)?.name ?: "this server"
        when (type) {
            INCIDENT_ENABLED -> {
                val until = message.content?.let { time(view.context, it) }
                built.append(if (until != null) " enabled security actions until $until." else " enabled security actions.")
            }
            INCIDENT_DISABLED -> built.append(" disabled security actions.")
            INCIDENT_RAID -> built.append(" reported a raid in $guildName.")
            else -> built.append(" reported a false alarm in $guildName.")
        }
        return built
    }

    // endregion

    // region alert card

    /** An AutoMod activity alert's embed, rather than a blocked or flagged message's. */
    private fun isAlert(embed: MessageEmbed): Boolean =
        field(embed, "notification_type").isNotEmpty() || (field(embed, "raid_type").isNotEmpty() && field(embed, "rule_name").isEmpty())

    private fun field(embed: MessageEmbed, name: String): String = try {
        AutoModUtils.INSTANCE.getEmbedFieldValue(embed, name)
    } catch (_: Throwable) {
        ""
    }

    private fun headline(alert: MessageEmbed): String = when {
        field(alert, "notification_type") == "activity_alerts_enabled" -> "turned on activity alerts"
        field(alert, "notification_type") == "interaction_blocked" -> "has blocked an app's message"
        field(alert, "notification_type") == "mention_raid" || field(alert, "raid_type") == "MENTION_RAID" -> "has detected unusual mention activity"
        field(alert, "raid_type") == "JOIN_RAID" -> "has detected unusual join activity"
        else -> "has detected unusual activity"
    }

    /**
     * The card under an alert: its details instead of a blocked message's author, text and rule (which it doesn't
     * have), and without the blocked message's Actions and Report Issues.
     */
    private fun card(row: View, embed: MessageEmbed) {
        val alert = isAlert(embed)
        for (id in cardViews) {
            val view = row.findViewById<View>(id) ?: continue
            if (alert) {
                if (view.visibility != View.GONE) {
                    view.visibility = View.GONE
                    hidden[view] = true
                }
            } else if (hidden.remove(view) != null) {
                view.visibility = View.VISIBLE
            }
        }
        if (!alert) return
        val context = row.context
        row.findViewById<TextView>(usernameId)?.text = title(embed)
        val details = details(context, embed)
        row.findViewById<SimpleDraweeSpanTextView>(contentId)?.apply {
            setDraweeSpanStringBuilder(DraweeSpanStringBuilder().also { it.append(details) })
            visibility = if (details.isEmpty()) View.GONE else View.VISIBLE
        }
    }

    private fun title(alert: MessageEmbed): String = when {
        field(alert, "notification_type") == "activity_alerts_enabled" -> "Activity alerts turned on"
        field(alert, "notification_type") == "interaction_blocked" -> "App message blocked"
        field(alert, "notification_type") == "mention_raid" || field(alert, "raid_type") == "MENTION_RAID" -> "Possible mention raid"
        field(alert, "raid_type") == "JOIN_RAID" -> "Possible join raid"
        else -> "Unusual activity"
    }

    /** One line per detail the alert has. */
    private fun details(context: Context, alert: MessageEmbed): String {
        val lines = ArrayList<String>()
        count(field(alert, "join_attempts"))?.let { lines.add(if (it == 1) "1 join attempt" else "$it join attempts") }
        count(field(alert, "dms_sent"))?.let { lines.add(if (it == 1) "1 DM sent" else "$it DMs sent") }
        time(context, field(alert, "raid_datetime"))?.let { lines.add("Detected $it") }
        time(context, field(alert, "suspicious_mention_activity_until"))?.let { lines.add("Mentions limited until $it") }
        reason(field(alert, "resolved_reason"))?.let { lines.add("Resolved: $it") }
        return lines.joinToString("\n")
    }

    private fun count(value: String): Int? = value.trim().toIntOrNull()?.takeIf { it > 0 }

    /** The reasons for resolving an alert, as the docs describe them. */
    private fun reason(value: String): String? = when (value) {
        "" -> null
        "LEGITIMATE_ACTIVITY" -> "the activity was expected"
        "LEGITIMATE_ACCOUNTS" -> "the accounts were legitimate"
        "LEGITIMATE_DMS" -> "the DMs were legitimate"
        "DM_SPAM" -> "DM spam, and the spammers were removed"
        "JOIN_RAID" -> "a join raid, and the raiders were removed"
        else -> "other reason"
    }

    // endregion

    /**
     * An ISO 8601 time as the phone shows dates and times, or null. Discord writes these as
     * "2023-08-15 22:25:33.184657+00:00" (a space, microseconds, an offset) or with a T and Z.
     */
    private fun time(context: Context, value: String): String? {
        val match = TIME.matcher(value.trim())
        if (!match.matches()) return null
        val calendar = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        calendar.clear()
        calendar.set(
            match.group(1)!!.toInt(), match.group(2)!!.toInt() - 1, match.group(3)!!.toInt(),
            match.group(4)!!.toInt(), match.group(5)!!.toInt(), match.group(6)!!.toInt(),
        )
        var millis = calendar.timeInMillis
        val zone = match.group(7)
        if (zone != null && zone != "Z") {
            val sign = if (zone[0] == '-') -1 else 1
            val digits = zone.substring(1).replace(":", "")
            val minutes = digits.substring(0, 2).toInt() * 60 + (if (digits.length >= 4) digits.substring(2, 4).toInt() else 0)
            millis -= sign * minutes * 60_000L
        }
        val date = java.util.Date(millis)
        return android.text.format.DateFormat.getMediumDateFormat(context).format(date) + " " +
            android.text.format.DateFormat.getTimeFormat(context).format(date)
    }

    private companion object {
        /** Message types: AutoMod's actions, and the security actions messages (docs.discord.food). */
        const val AUTOMOD_ACTION = 24
        const val INCIDENT_ENABLED = 36
        const val INCIDENT_DISABLED = 37
        const val INCIDENT_RAID = 38
        const val INCIDENT_FALSE_ALARM = 39

        val TIME: Pattern = Pattern.compile("(\\d{4})-(\\d{2})-(\\d{2})[ T](\\d{2}):(\\d{2}):(\\d{2})(?:\\.\\d+)?(Z|[+-]\\d{2}:?\\d{2})?")
    }
}
