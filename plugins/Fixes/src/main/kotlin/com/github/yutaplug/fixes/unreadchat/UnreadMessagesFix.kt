package com.github.yutaplug.fixes.unreadchat

import android.content.Context
import com.aliucord.api.SettingsAPI
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.chatposition.ChatPosition
import com.github.yutaplug.fixes.chatposition.FirstUnread
import com.github.yutaplug.fixes.chatposition.UnreadCounter

/**
 * What a chat does with unread messages and where it opens, one option per part. They were fixes of their own until
 * 1.2.46 ([mergeOldSwitches]); the id is the first one's.
 */
internal class UnreadMessagesFix :
    Fix(
        "FirstUnread",
        "Unread messages",
        "Changes where chats open and when new messages count as read. Pick the parts you want in its options.",
    ) {
    private val openAtFirst = FixOption(
        OPEN_AT_FIRST,
        "Open at the first unread message",
        "Opening a channel with many unread messages starts at the first of them, at the top of the screen, instead " +
            "of somewhere in the middle of them. Messages you missed while the app was in the background aren't marked " +
            "as read before you see them.",
        true,
    )

    private val keepPosition = FixOption(
        KEEP_POSITION,
        "Remember chat position",
        "Coming back to a channel returns to where you were in it, instead of a few messages below or the newest " +
            "message.",
        true,
    )

    private val exactCount = FixOption(
        "firstUnreadExactCount",
        "Exact number of new messages",
        "The bar above the chat says how many new messages there are, instead of stopping at \"25+\" or \"50+\". Counts up " +
            "to 1000 by asking Discord for the messages, so it uses a little more data and takes a moment.",
        false,
    )

    private val whileCovered = FixOption(
        WHILE_COVERED,
        "Unread while the chat is covered",
        "New messages in the open channel stay unread while you're in the channel list, the member list or another " +
            "tab, until you go back to the chat.",
        false,
    )

    private val clearOnSend = FixOption(
        CLEAR_ON_SEND,
        "Clear the New messages line when sending",
        "Sending a message in a channel takes away the red \"New messages\" line and the bar at the top that counts " +
            "the new messages.",
        false,
    )

    private val keepCount = FixOption(
        "unreadKeepCount",
        "Keep the number of new messages",
        "Going to an older message, like by tapping a reply, no longer changes the number on the bar above the chat.",
        true,
    )

    override val fixOptions = listOf(openAtFirst, keepPosition, keepCount, exactCount, whileCovered, clearOnSend)

    private val counter by lazy { UnreadCounter(this) }

    /** Each part with the option that turns it on. */
    private val parts by lazy {
        listOf(
            openAtFirst to FirstUnread(patcher.api),
            keepPosition to ChatPosition(patcher.api),
            keepCount to counter.kept,
            whileCovered to UnreadWhileAway(patcher.api),
            clearOnSend to ReadOnSend(patcher.api),
        )
    }

    override fun start(context: Context) {
        counter.start(isOptionOn(exactCount))
        for ((option, part) in parts) part.turn(isOptionOn(option))
    }

    override fun stop(context: Context) {
        for ((_, part) in parts) part.turn(false)
        counter.stop()
    }

    override fun onOptionChanged(option: FixOption) {
        val on = isOptionOn(option)
        if (option === exactCount) counter.turn(on)
        for ((its, part) in parts) if (its === option) part.turn(on)
    }

    companion object {
        private const val OPEN_AT_FIRST = "unreadOpenAtFirst"
        private const val KEEP_POSITION = "unreadKeepPosition"
        private const val WHILE_COVERED = "unreadWhileCovered"
        private const val CLEAR_ON_SEND = "unreadClearOnSend"

        private const val FIRST = "enabled_FirstUnread"
        private const val POSITION = "enabled_ChatPosition"
        private const val COVERED = "enabled_UnreadWhileAway"
        private const val SEND = "enabled_ReadOnSend"

        /**
         * Turns the switches of the fixes this one was made of into its options, once. Whoever turned any of them on
         * keeps all they had, also the two that were on by default. For everyone else it's off, like any optional fix.
         */
        fun mergeOldSwitches(settings: SettingsAPI) {
            if (!settings.exists(POSITION) && !settings.exists(COVERED) && !settings.exists(SEND)) return
            val covered = settings.getBool(COVERED, false)
            val send = settings.getBool(SEND, false)
            if (settings.getBool(FIRST, false) || settings.getBool(POSITION, false) || covered || send) {
                settings.setBool(OPEN_AT_FIRST, settings.getBool(FIRST, true))
                settings.setBool(FIRST, true)
            }
            settings.setBool(KEEP_POSITION, settings.getBool(POSITION, true))
            settings.setBool(WHILE_COVERED, covered)
            settings.setBool(CLEAR_ON_SEND, send)
            for (key in listOf(POSITION, COVERED, SEND)) settings.remove(key)
        }
    }
}
