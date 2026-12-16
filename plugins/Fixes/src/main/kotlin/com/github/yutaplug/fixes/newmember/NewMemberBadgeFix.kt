package com.github.yutaplug.fixes.newmember

import android.content.Context
import android.graphics.drawable.Drawable
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.content.ContextCompat
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemMessage
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.discord.widgets.chat.list.entries.MessageEntry
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.ThemeUi
import java.util.WeakHashMap

/**
 * Newer Discord's new member badge: a green flower after the name, above messages of people who joined the server
 * within the last 7 days. Its rules are newer Discord's own (`useNewMemberBadge`): not for bots, not for someone who
 * left and came back ([RejoinedMembers]), and not in a server that's less than 7 days old itself, where everyone is
 * new. 126.21 already has the badge's text, "I'm new here, say hi!", shown here on a tap.
 *
 * The badge is made the first time a row needs one, and put into the header's chain of views just
 * before Discord's tag (Bot, OP). Not between the tag and the time: UncappedTimestamps puts the time right after the tag
 * on every bind, and the badge was then drawn over it.
 */
internal class NewMemberBadgeFix :
    Fix(
        "NewMemberBadge",
        "New member badge",
        "Shows a green flower next to the name, in chat, of people who joined the server in the last 7 days, like " +
            "newer Discord. Tap it to see what it means.",
    ) {
    private val headerId by lazy { Utils.getResId("chat_list_adapter_item_text_header", "id") }
    private val tagId by lazy { Utils.getResId("chat_list_adapter_item_text_tag", "id") }
    private val textId by lazy { Utils.getResId("new_member_badge_tooltip_text", "string") }
    private val badgeId = View.generateViewId()

    private val rejoined by lazy { RejoinedMembers(logger) }
    private val badges = WeakHashMap<View, Boolean>()

    override fun start(context: Context) {
        rejoined.start(patcher)
        patcher.patch(
            WidgetChatListAdapterItemMessage::class.java.getDeclaredMethod("onConfigure", Integer.TYPE, ChatListEntry::class.java),
            Hook { call ->
                val entry = call.args[1] as? MessageEntry ?: return@Hook
                val row = (call.thisObject as WidgetChatListAdapterItemMessage).itemView
                try {
                    if (isNew(entry)) {
                        show(row)
                    } else if (badges.isNotEmpty()) {
                        row.findViewById<View>(badgeId)?.visibility = View.GONE
                    }
                } catch (e: Throwable) {
                    logger.error("Couldn't show the new member badge", e)
                }
            },
        )
    }

    override fun stop(context: Context) {
        rejoined.stop()
        for (badge in ArrayList(badges.keys)) remove(badge)
        badges.clear()
    }

    private fun isNew(entry: MessageEntry): Boolean {
        // Only in servers, and only for authors Discord has as members (webhooks aren't).
        val member = entry.author ?: return false
        val joinedAt = member.joinedAt?.g() ?: return false
        val now = System.currentTimeMillis()
        if (now - joinedAt > NEW_FOR_MS) return false
        val server = member.guildId
        if (server == 0L || now - ((server ushr 22) + DISCORD_EPOCH) < NEW_FOR_MS) return false
        return entry.message.author?.e() != true && !rejoined.contains(joinedAt)
    }

    private fun show(row: View) {
        // Rows of messages grouped under the first one have no header.
        val header = row.findViewById<View>(headerId) as? ConstraintLayout ?: return
        val badge = header.findViewById<View>(badgeId) ?: add(header, row) ?: return
        badge.visibility = View.VISIBLE
    }

    private fun add(header: ConstraintLayout, row: View): View? {
        val tag = header.findViewById<View>(tagId) ?: return null
        if (tag.parent !== header) return null
        // Whatever comes before the tag now: Discord's role icon, or a view another plugin put there.
        val tagParams = tag.layoutParams as ConstraintLayout.LayoutParams
        val before = header.findViewById<View>(tagParams.startToEnd) ?: return null
        val beforeParams = before.layoutParams as? ConstraintLayout.LayoutParams ?: return null
        val context = header.context
        val icon = icon(context) ?: return null

        val badge = ImageView(context)
        badge.id = badgeId
        badge.setImageDrawable(icon)
        badge.setColorFilter(ContextCompat.getColor(context, Utils.getResId("status_green_600", "color")))
        val text = if (textId != 0) context.getString(textId) else "I'm new here, say hi!"
        badge.contentDescription = text
        badge.setOnClickListener { Utils.showToast(text) }
        // Holding it opens the message's menu, like holding the rest of the row.
        badge.setOnLongClickListener { row.performLongClick() }

        // As big as the role icon, and growing with the text like it.
        val size = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, SIZE_SP, context.resources.displayMetrics).toInt()
        val params = ConstraintLayout.LayoutParams(size, size)
        params.marginStart = ThemeUi.dp(context, 4)
        params.topToTop = ConstraintLayout.LayoutParams.PARENT_ID
        params.bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID
        params.startToEnd = before.id
        params.endToStart = tag.id
        header.addView(badge, params)
        beforeParams.endToStart = badgeId
        before.layoutParams = beforeParams
        tagParams.startToEnd = badgeId
        tag.layoutParams = tagParams
        badges[badge] = true
        return badge
    }

    /** Takes [badge] out and joins the views on both sides of it again. */
    private fun remove(badge: View) {
        val header = badge.parent as? ViewGroup ?: return
        val own = badge.layoutParams as? ConstraintLayout.LayoutParams ?: return
        var i = 0
        while (i < header.childCount) {
            val view = header.getChildAt(i++)
            val params = view.layoutParams as? ConstraintLayout.LayoutParams ?: continue
            if (params.endToStart != badgeId && params.startToEnd != badgeId) continue
            if (params.endToStart == badgeId) params.endToStart = own.endToStart
            if (params.startToEnd == badgeId) params.startToEnd = own.startToEnd
            view.layoutParams = params
        }
        header.removeView(badge)
    }

    private fun icon(context: Context): Drawable? {
        val own = resources ?: return null
        val id = own.getIdentifier("ic_new_member_24dp", "drawable", "com.github.yutaplug.fixes")
        return if (id == 0) null else own.getDrawable(id, context.theme).mutate()
    }

    companion object {
        /** How long someone is new to a server, and a server is too new to have new members: 7 days. */
        const val NEW_FOR_MS = 7 * 24 * 60 * 60 * 1000L

        private const val DISCORD_EPOCH = 1420070400000L
        private const val SIZE_SP = 18f
    }
}
