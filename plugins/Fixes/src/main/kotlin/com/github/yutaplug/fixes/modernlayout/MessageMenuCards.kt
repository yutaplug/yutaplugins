package com.github.yutaplug.fixes.modernlayout

import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.app.AppBottomSheet
import com.discord.utilities.view.recycler.PaddedItemDecorator
import com.discord.widgets.chat.list.actions.WidgetChatListActions
import com.discord.widgets.chat.list.actions.WidgetChatListActionsEmojisAdapter
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.messagegestures.TapTapFix
import com.github.yutaplug.fixes.messagemenu.MessageRows

/** The menu from holding a message on cards, with newer Discord's bigger emojis above them. */
internal class MessageMenuCards(fix: Fix, sheet: AppBottomSheet, list: LinearLayout) :
    SheetCards<WidgetChatListActions.Model>(fix, sheet, list, MessageRows, topRoom = 14) {
    private val hint = (fix.plugin.fixes.firstOrNull { it is TapTapFix } as? TapTapFix)?.let { DoubleTapHint(it, list) }

    override fun show(model: WidgetChatListActions.Model) {
        var emojis: RecyclerView? = null
        var i = 0
        while (i < list.childCount) (list.getChildAt(i++) as? RecyclerView)?.let { emojis = it }
        emojis?.let { spreadEmojis(it, model) }
        hint?.show(model, emojis)
        arrange()
    }

    override fun newerText(row: TextView, key: String): String? = when (key) {
        "edit" -> string("edit_message")
        "delete" -> string("delete_message")
        "pin" -> string(if (row.text.toString() == string("unpin")) "unpin_message" else "pin_message")
        else -> null
    }

    override fun newerIcon(row: TextView, key: String): Drawable? = if (key == MessageRows.APPS) ownIcon("ic_search_bot") else null

    override fun opensMore(key: String) = key == MessageRows.APPS || key == MessageRows.REMINDER

    /** The emojis, spread over the cards' width. */
    private fun spreadEmojis(emojis: RecyclerView, model: WidgetChatListActions.Model) {
        if (emojis.visibility != View.VISIBLE) return
        val side = ThemeUi.dp(context, SIDE)
        emojis.setPaddingRelative(side, side, side, 0)
        val adapter = emojis.adapter as? WidgetChatListActionsEmojisAdapter ?: return
        emojis.itemAnimator = null
        val row = EmojiRow(emojis, model.recentEmojis.size)
        if (row.count < 2) return
        // Discord's own spacing, for its smaller buttons, was just added.
        while (emojis.itemDecorationCount > 0) emojis.removeItemDecorationAt(0)
        emojis.addItemDecoration(PaddedItemDecorator(0, row.space, 0, true))
        // Already so, unless Discord's call wasn't caught below.
        if (adapter.itemCount != row.count) adapter.setData(model.recentEmojis, row.count)
    }

    /** How many buttons fit in the menu's emoji row, up to newer Discord's six (more only on tablets), and their gap. */
    class EmojiRow(emojis: RecyclerView, recent: Int) {
        val count: Int
        val space: Int

        init {
            val context = emojis.context
            val side = ThemeUi.dp(context, SIDE)
            val full = if (emojis.width > 0) emojis.width else context.resources.displayMetrics.widthPixels
            val width = full - 2 * side
            val size = ThemeUi.dp(context, EMOJI_BUTTON)
            val fits = (width + side / 2) / (size + side / 2)
            val spread = (width + side) / (size + side)
            count = Math.min(recent + 1, Math.min(fits, Math.max(EMOJIS, spread)))
            // Fewer emojis than fit stay next to each other.
            space = if (count < 2 || count < Math.min(fits, EMOJIS)) side else (width - count * size) / (count - 1)
        }
    }

    companion object {
        const val EMOJI_BUTTON = 48
        private const val EMOJIS = 6

        fun start(fix: Fix) {
            val setUp = WidgetChatListActions::class.java.getDeclaredMethod("configureUI", WidgetChatListActions.Model::class.java)
            follow(fix, setUp, MessageRows) { sheet, list -> MessageMenuCards(fix, sheet, list) }
            // Discord's count is for its smaller buttons. Changing the list after it was set is worked out in the
            // background, and the last button then came late.
            fix.patcher.patch(
                WidgetChatListActionsEmojisAdapter::class.java
                    .getDeclaredMethod("setData", List::class.java, Int::class.javaPrimitiveType),
                PreHook { call ->
                    try {
                        val emojis = (call.thisObject as WidgetChatListActionsEmojisAdapter).recycler
                        call.args[1] = EmojiRow(emojis, (call.args[0] as List<*>).size).count
                    } catch (e: Throwable) {
                        fix.logger.error("Couldn't count the message menu's emojis", e)
                    }
                },
            )
            // Only this menu uses these, for its few emojis.
            fix.patcher.patch(
                WidgetChatListActionsEmojisAdapter::class.java
                    .getDeclaredMethod("onCreateViewHolder", ViewGroup::class.java, Int::class.javaPrimitiveType),
                Hook { call ->
                    try {
                        emojiButton((call.result as? RecyclerView.ViewHolder ?: return@Hook).itemView)
                    } catch (e: Throwable) {
                        fix.logger.error("Couldn't restyle an emoji of the message menu", e)
                    }
                },
            )
        }

        private fun emojiButton(view: View) {
            val context = view.context
            val size = ThemeUi.dp(context, EMOJI_BUTTON)
            val params = view.layoutParams ?: return
            params.width = size
            params.height = size
            view.layoutParams = params
            val radius = ThemeUi.dp(context, 8).toFloat()
            view.background = ModernShapes.pressable(
                context,
                CardPiece(
                    ThemeBackgrounds.onPage(context) ?: ModernColors.button(context),
                    radius,
                    first = true,
                    last = true,
                ),
                CardPiece(-1, radius, first = true, last = true),
            )
        }
    }
}
