package com.github.yutaplug.fixes.readablenames

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.discord.widgets.channels.memberlist.adapter.ChannelMembersListAdapter
import com.discord.widgets.channels.memberlist.adapter.ChannelMembersListViewHolderMember
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemMessage
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixChoice
import com.github.yutaplug.fixes.OpenActivities
import com.github.yutaplug.fixes.profilestyles.NameLook
import de.robv.android.xposed.XC_MethodHook
import java.lang.ref.WeakReference

/**
 * Role colors that are hard to read on the theme's background get a lighter or darker shade ([NameContrast], against
 * what [ListBackdrop] finds behind the list): names above messages, in the line above replies, and in the member list.
 *
 * Discord sets a name's color each time it shows the row, so it's only corrected here right after, once every other
 * hook has had its turn. Names that Profile effects draws in several colors don't show the view's own color; it asks
 * [fit] for each look it's about to draw there.
 */
internal class ReadableNamesFix :
    Fix(
        "LetMeRead",
        "Readable names",
        "Names in a role color that's hard to see on your theme's background are shown in a lighter or darker shade " +
            "of it, in chat, above replies and in the member list. Works with custom themes, background pictures and " +
            "role gradients.",
    ) {
    private val strength = FixChoice(
        "readableNamesStrength",
        "Strength",
        "How clearly names have to stand out. Higher changes more colors, and changes them more.",
        listOf("Low" to "2", "Medium" to "3", "High" to "4.5", "Very high" to "7"),
        "3",
    )

    override val fixChoices get() = listOf(strength)

    private val chatNameId by lazy { Utils.getResId("chat_list_adapter_item_text_name", "id") }
    private val replyNameId by lazy { Utils.getResId("chat_list_adapter_item_text_decorator_reply_name", "id") }
    private val memberNameId by lazy { Utils.getResId("channel_members_list_item_name", "id") }
    private val usernameTextId by lazy { Utils.getResId("username_text", "id") }
    private val chatListId by lazy { Utils.getResId("chat_list_recycler", "id") }
    private val memberPanelId by lazy { Utils.getResId("widget_connected_list", "id") }

    private var wanted = 3.0
    private var backdrop: ListBackdrop? = null

    /** The member list last used: a row isn't in its list yet while it's being filled. */
    private var memberList = WeakReference<RecyclerView>(null)

    override fun start(context: Context) {
        wanted = choiceOf(strength).toDoubleOrNull() ?: 3.0
        backdrop = ListBackdrop(logger)
        running = this
        patcher.patch(
            WidgetChatListAdapterItemMessage::class.java.getDeclaredMethod("onConfigure", Integer.TYPE, ChatListEntry::class.java),
            afterOthers { call ->
                val item = call.thisObject as WidgetChatListAdapterItemMessage
                val behind = behind(item.adapter.recycler)
                item.itemView.findViewById<TextView>(chatNameId)?.let { correct(it, behind) }
                val reply = item.itemView.findViewById<TextView>(replyNameId)
                if (reply != null && reply.visibility == View.VISIBLE) correct(reply, behind)
            },
        )
        patcher.patch(
            ChannelMembersListViewHolderMember::class.java.getDeclaredMethod(
                "bind",
                ChannelMembersListAdapter.Item.Member::class.java,
                Function0::class.java,
            ),
            afterOthers { call ->
                val row = (call.thisObject as ChannelMembersListViewHolderMember).itemView
                val name = row.findViewById<View>(memberNameId)?.findViewById<TextView>(usernameTextId)
                if (name != null) correct(name, behind(memberListOf(row)))
            },
        )
        redrawNames()
    }

    override fun stop(context: Context) {
        if (running === this) running = null
        backdrop?.clear()
        backdrop = null
        memberList.clear()
        redrawNames()
    }

    /** After-hooks run lowest priority first, so this one sees the color the others left. */
    private fun afterOthers(run: (XC_MethodHook.MethodHookParam) -> Unit) =
        object : XC_MethodHook(PRIORITY_HIGHEST) {
            override fun afterHookedMethod(call: MethodHookParam) {
                try {
                    run(call)
                } catch (e: Throwable) {
                    logger.error("Couldn't make a name readable", e)
                }
            }
        }

    /** How bright it is behind [list], or -1 when that isn't known. */
    private fun behind(list: RecyclerView?): Double = if (list == null) -1.0 else backdrop?.behind(list) ?: -1.0

    private fun correct(name: TextView, behind: Double) {
        if (behind < 0) return
        val color = name.currentTextColor
        val readable = NameContrast.readable(color, behind, wanted)
        if (readable != color) name.setTextColor(readable)
    }

    private fun memberListOf(row: View): RecyclerView? {
        (row.parent as? RecyclerView)?.let { return it }
        memberList.get()?.let { if (it.isAttachedToWindow) return it }
        var context = row.context
        while (context !is Activity) context = (context as? ContextWrapper)?.baseContext ?: return null
        val list = context.findViewById<ViewGroup>(memberPanelId)?.getChildAt(0) as? RecyclerView ?: return null
        memberList = WeakReference(list)
        return list
    }

    /** [look] with each of its colors readable, or [look] itself when they all are. Looks are shared, so never changed. */
    private fun readable(look: NameLook, behind: Double): NameLook {
        // Neon and pop letters are always white; their color is only the glow or shadow behind them.
        if (behind < 0 || look.effect == NameLook.NEON || look.effect == NameLook.POP) return look
        var changed: IntArray? = null
        var index = 0
        while (index < look.colors.size) {
            val color = look.colors[index]
            val readable = NameContrast.readable(color, behind, wanted)
            if (readable != color) {
                val copy = changed ?: look.colors.clone().also { changed = it }
                copy[index] = readable
            }
            index++
        }
        return NameLook(look.fontId, look.effect, changed ?: return look)
    }

    /** Shows the names in the open lists again, with or without corrected colors. */
    private fun redrawNames() {
        Utils.mainThread.post {
            for (screen in OpenActivities.all()) {
                val root = screen.window?.peekDecorView() as? ViewGroup ?: continue
                root.findViewById<RecyclerView>(chatListId)?.adapter?.notifyDataSetChanged()
                (root.findViewById<ViewGroup>(memberPanelId)?.getChildAt(0) as? RecyclerView)?.adapter?.notifyDataSetChanged()
            }
        }
    }

    companion object {
        /** The fix while it's on; holds no views. */
        private var running: ReadableNamesFix? = null

        /** For Profile effects: how a name in the chat list [list] is drawn. Main thread only, like [fitMember]. */
        fun fit(look: NameLook?, list: RecyclerView?): NameLook? {
            val fix = running ?: return look
            if (look == null || look.colors.isEmpty()) return look
            return fix.readable(look, fix.behind(list))
        }

        /** The same for a name in the member list, in [row]. */
        fun fitMember(look: NameLook?, row: View): NameLook? {
            val fix = running ?: return look
            if (look == null || look.colors.isEmpty()) return look
            return fix.readable(look, fix.behind(fix.memberListOf(row)))
        }
    }
}
