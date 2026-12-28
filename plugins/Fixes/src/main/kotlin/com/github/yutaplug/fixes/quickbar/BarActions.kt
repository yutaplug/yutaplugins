package com.github.yutaplug.fixes.quickbar

import android.content.Context
import android.graphics.drawable.Drawable
import androidx.core.content.ContextCompat
import com.aliucord.Logger
import com.aliucord.Utils
import com.discord.models.message.Message
import com.discord.stores.StoreStream
import com.discord.utilities.threads.ThreadUtils
import com.github.yutaplug.fixes.Fixes
import com.github.yutaplug.fixes.messagegestures.QuickActions
import com.github.yutaplug.fixes.messagegestures.QuickReactions
import com.github.yutaplug.fixes.messagegestures.ReactionEmoji
import com.github.yutaplug.fixes.messagemenu.MenuFix
import com.github.yutaplug.fixes.messagemenu.MenuIcons
import com.github.yutaplug.fixes.messagemenu.MenuOrder
import com.github.yutaplug.fixes.messagemenu.MenuRows
import com.github.yutaplug.fixes.messagemenu.MessageMenuFix
import com.github.yutaplug.fixes.messagemenu.MessageRows
import org.json.JSONArray

/**
 * What the bar can do, and what the user picked, in order. An action is a row of the message menu (by its key in
 * [MessageRows]), an emoji to react with ([EMOJI] and the emoji as [ReactionEmoji] saves it), or [PICK].
 */
internal class BarActions(private val plugin: Fixes) {
    /** The message menu's fix: it knows every row, also other plugins', while it's off too. */
    val menu: MenuFix? get() = plugin.fixes.firstOrNull { it is MessageMenuFix } as? MenuFix

    fun chosen(): List<String> {
        val saved = plugin.settings.getString(SAVED, "")
        if (saved.isEmpty()) return DEFAULTS
        return try {
            val all = JSONArray(saved)
            val keys = ArrayList<String>(all.length())
            var i = 0
            while (i < all.length()) keys.add(all.getString(i++))
            keys
        } catch (e: Throwable) {
            logger.error("Couldn't read the chosen actions", e)
            DEFAULTS
        }
    }

    fun save(keys: List<String>) = plugin.settings.setString(SAVED, JSONArray(keys).toString())

    fun reset() {
        plugin.settings.remove(SAVED)
    }

    /** The menu's rows there can be now. */
    private fun menuRows(): List<String> =
        menu?.layout?.allRows()?.filter { !MenuOrder.isDivider(it) && it != MenuRows.SHOW_MORE } ?: emptyList()

    /** The chosen ones first, then everything else. */
    fun all(): List<String> {
        val rows = menuRows()
        val all = LinkedHashSet<String>()
        for (key in chosen()) if (isOwn(key) || key in rows) all.add(key)
        all.add(PICK)
        all.addAll(rows)
        return ArrayList(all)
    }

    /** [placed] is what the page has now. Chosen rows whose plugin is off aren't on it, and are kept for when it's back. */
    fun saveListed(placed: List<String>) {
        val rows = menuRows()
        save(placed + chosen().filter { !isOwn(it) && it !in rows })
    }

    /** What the bar shows for [message]. */
    fun fitting(message: Message): List<String> {
        val rows = HashSet(menuRows())
        return chosen().filter { (isOwn(it) || it in rows) && fits(it, message) }
    }

    /**
     * Whether [key] can be done with [message], by the menu's own rules. Nobody knows when another plugin shows its
     * row, so those always fit, and say so when tapped where the menu doesn't have them ([MenuTap]).
     */
    private fun fits(key: String, message: Message): Boolean = try {
        emojiOf(key)?.let { return QuickReactions.canReact(message, it) }
        val sent = !message.isLocal && !message.isFailed
        val manage = QuickActions.manageContext(message)
        when (key) {
            PICK -> sent && manage?.canAddReactions == true
            "reply" -> QuickActions.canReply(message)
            "edit" -> QuickActions.canEdit(message)
            "delete" -> manage?.canDelete == true
            "copy" -> !message.content.isNullOrEmpty() && !message.isLocalApplicationCommand
            "report" -> sent && !QuickActions.isOwn(message)
            "pin" -> sent && manage?.canTogglePinned == true
            "mark_unread" -> sent && manage?.canMarkUnread == true
            "resend" -> message.canResend()
            "manage_reactions" -> message.reactionsMap.isNotEmpty()
            "remove_all_reactions" -> message.reactionsMap.isNotEmpty() && manage?.canManageMessages == true
            "publish" -> canPublish(message)
            "start_thread" -> canStartThread(message)
            "copy_id" -> sent && StoreStream.getUserSettings().isDeveloperMode
            "share" -> sent && (StoreStream.getUserSettings().isDeveloperMode || MessageRows.otherLabel(key, plugin) != null)
            MessageRows.MESSAGE -> isSomeoneElse(message) && channelOf(message)?.D() != DM
            MessageRows.MENTION -> isSomeoneElse(message) && QuickActions.canReply(message)
            else -> true
        }
    } catch (e: Throwable) {
        logger.error("Couldn't check whether $key can be done", e)
        false
    }

    private fun channelOf(message: Message) = StoreStream.getChannels().getChannel(message.channelId)

    private fun isSomeoneElse(message: Message) = message.author != null && !message.isWebhook && !QuickActions.isOwn(message)

    private fun canPublish(message: Message): Boolean {
        val manage = QuickActions.manageContext(message) ?: return false
        return (manage.canEdit || manage.canManageMessages) && channelOf(message)?.D() == ANNOUNCEMENTS &&
            message.type == 0 && !message.isCrossposted
    }

    private fun canStartThread(message: Message): Boolean {
        val channel = channelOf(message) ?: return false
        return ThreadUtils.INSTANCE.canCreatePublicThread(
            StoreStream.getPermissions().permissionsByChannel[message.channelId],
            channel,
            message,
            StoreStream.getGuilds().getGuild(channel.i()),
        )
    }

    fun labelOf(key: String, context: Context): String {
        val emoji = emojiOf(key)
        return when {
            emoji != null -> "React with " + if (emoji.id == null) emoji.name else ":${emoji.name}:"
            key == PICK -> "React with any emoji"
            else -> menu?.layout?.labelOf(key, context) ?: key
        }
    }

    /** In one color without any see-through look, to be tinted. */
    fun iconOf(key: String, context: Context): Drawable? {
        if (!isOwn(key)) return menu?.layout?.iconOf(key, context)
        val id = context.resources.getIdentifier("ic_reaction_24dp", "drawable", "com.discord")
        val icon = (if (id == 0) null else ContextCompat.getDrawable(context, id)?.mutate()) ?: return null
        return MenuIcons.solid(icon, context)
    }

    /** Adds the emoji [saved] last. */
    fun addEmoji(saved: String) {
        val now = chosen()
        if (EMOJI + saved in now) {
            Utils.showToast("That emoji is already in the bar")
            return
        }
        save(now + (EMOJI + saved))
        Utils.showToast("Added to the bar")
    }

    companion object {
        /** Opens Discord's emoji picker to react. */
        const val PICK = "fixes:pick"
        private const val EMOJI = "emoji:"
        private const val SAVED = "quickBarActions"

        /** Channel types. */
        private const val DM = 1
        private const val ANNOUNCEMENTS = 5

        private val DEFAULTS = listOf(
            "reply",
            "edit",
            "copy",
            EMOJI + "\uD83D\uDC4D",
            EMOJI + ReactionEmoji.DEFAULT,
            EMOJI + "\uD83D\uDE02",
            PICK,
            "delete",
        )

        private val logger = Logger("Fixes/QuickBar")

        fun emojiOf(key: String): ReactionEmoji? = if (key.startsWith(EMOJI)) ReactionEmoji.parse(key.substring(EMOJI.length)) else null

        /** Whether it isn't a row of the menu. */
        private fun isOwn(key: String) = key == PICK || key.startsWith(EMOJI)
    }
}
