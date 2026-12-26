package com.github.yutaplug.fixes.channelmenu

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.utils.RxUtils.await
import com.aliucord.utils.RxUtils.subscribe
import com.discord.api.channel.Channel
import com.discord.api.permission.Permission
import com.discord.models.domain.emoji.Emoji
import com.discord.stores.StoreStream
import com.discord.utilities.permissions.PermissionUtils
import com.discord.utilities.rest.RestAPI
import com.discord.utilities.view.recycler.PaddedItemDecorator
import com.discord.widgets.channels.list.WidgetChannelsListItemThreadActions
import com.discord.widgets.chat.input.emoji.EmojiPickerContextType
import com.discord.widgets.chat.input.emoji.EmojiPickerListener
import com.discord.widgets.chat.input.emoji.EmojiPickerNavigator
import com.discord.widgets.chat.list.actions.WidgetChatListActionsEmojisAdapter
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.fakenitro.FakeEmojisFix
import com.github.yutaplug.fixes.modernlayout.MessageMenuCards
import com.github.yutaplug.fixes.modernlayout.ModernMessageMenuFix
import rx.Subscription

/**
 * The emojis at the top of a forum post's menu, which react to the post's first message: the message menu's own row, so
 * it looks the same there, also with Modern message menu on.
 */
internal object PostReactions {
    private const val EMOJIS = "dialog_chat_actions_add_reaction_emojis_list"

    /** The space next to the emojis and between them in 126.21, in dp. */
    private const val SIDE = 16
    private const val GAP = 8

    private val rowId by lazy { Utils.getResId(EMOJIS, "id") }

    fun isAllowed(post: Channel): Boolean = PermissionUtils.can(
        Permission.ADD_REACTIONS,
        StoreStream.getPermissions().permissionsByChannel[post.u()],
    )

    fun bind(fix: Fix, sheet: WidgetChannelsListItemThreadActions, post: Channel, shown: Boolean) {
        val list = sheet.view?.let { ThreadRows.listOf(sheet) } ?: return
        val existing = list.findViewById<RecyclerView>(rowId)
        if (existing != null || !shown) {
            if (!shown) existing?.visibility = View.GONE
            return
        }
        val row = newRow(list) ?: return
        // Under the header and its line.
        list.addView(row, Math.min(2, list.childCount))
        val adapter = WidgetChatListActionsEmojisAdapter(row)
        row.layoutManager = LinearLayoutManager(list.context, RecyclerView.HORIZONTAL, false)
        row.itemAnimator = null
        row.adapter = adapter
        adapter.onClickEmoji = { emoji ->
            react(fix, post, emoji)
            sheet.dismiss()
        }
        adapter.onClickMoreEmojis = {
            val listener = object : EmojiPickerListener {
                override fun onEmojiPicked(emoji: Emoji) = react(fix, post, emoji)
            }
            EmojiPickerNavigator.launchBottomSheet(sheet.parentFragmentManager, listener, EmojiPickerContextType.Chat.INSTANCE, null)
            sheet.dismiss()
        }
        load(fix, post, row, adapter)
    }

    private fun newRow(list: ViewGroup): RecyclerView? {
        val menu = LayoutInflater.from(list.context).inflate(Utils.getResId("widget_chat_list_actions", "layout"), list, false)
        val row = menu.findViewById<RecyclerView>(rowId) ?: return null
        (row.parent as ViewGroup).removeView(row)
        return row
    }

    /** Shows the emojis once Discord has them, only once per menu: they'd move under your finger otherwise. */
    private fun load(fix: Fix, post: Channel, row: RecyclerView, adapter: WidgetChatListActionsEmojisAdapter) {
        val modern = fix.plugin.fixes.any { it is ModernMessageMenuFix && it.started }
        // Its height from the start, so that the menu doesn't grow when they come.
        val button = if (modern) ThemeUi.dp(row.context, MessageMenuCards.EMOJI_BUTTON) else smallButton(row)
        val side = ThemeUi.dp(row.context, SIDE)
        row.setPaddingRelative(side, side, side, if (modern) 0 else side)
        row.minimumHeight = button + row.paddingTop + row.paddingBottom

        val fake = fix.plugin.fixes.firstOrNull { it is FakeEmojisFix } as? FakeEmojisFix
        val ask = { StoreStream.getEmojis().getEmojiSet(post.i(), post.k(), false, false) }
        val emojis = fake?.forReactions(ask) ?: ask()
        var asking: Subscription? = null
        var shown = false
        asking = emojis.subscribe {
            val recent = recentEmojis.orEmpty().filter { it.isUsable && it.isAvailable }
            Utils.mainThread.post {
                asking?.unsubscribe()
                if (shown) return@post
                shown = true
                try {
                    show(row, adapter, recent, modern, button)
                } catch (e: Throwable) {
                    fix.logger.error("Couldn't show the emojis for a post", e)
                    row.visibility = View.GONE
                }
            }
        }
    }

    private fun show(row: RecyclerView, adapter: WidgetChatListActionsEmojisAdapter, recent: List<Emoji>, modern: Boolean, button: Int) {
        if (recent.isEmpty()) {
            row.visibility = View.GONE
            return
        }
        val count: Int
        val space: Int
        if (modern) {
            val emojis = MessageMenuCards.EmojiRow(row, recent.size)
            count = emojis.count
            space = emojis.space
        } else {
            // As the message menu works it out.
            val gap = ThemeUi.dp(row.context, GAP)
            val full = if (row.width > 0) row.width else row.resources.displayMetrics.widthPixels
            val width = full - row.paddingStart - row.paddingEnd
            count = Math.max(2, Math.min(recent.size + 1, (width + gap) / (button + gap)))
            space = gap + Math.max(0, width - (count - 1) * gap - count * button) / (count - 1)
        }
        row.addItemDecoration(PaddedItemDecorator(0, space, 0, true))
        adapter.setData(recent, count)
    }

    private fun smallButton(row: View): Int = row.resources.getDimensionPixelSize(Utils.getResId("chat_input_emoji_size", "dimen"))

    private fun react(fix: Fix, post: Channel, emoji: Emoji) = Utils.threadPool.execute {
        // A post's first message has the post's own id.
        val error = RestAPI.getApi().addReaction(post.k(), post.k(), emoji.reactionKey).await().second
        if (error == null) {
            StoreStream.getEmojis().onEmojiUsed(emoji)
        } else {
            fix.logger.error("Couldn't react to post ${post.k()}", error)
            Utils.showToast("Couldn't react to the post")
        }
    }
}
