package com.github.yutaplug.fixes.memberlistspeed

import android.content.Context
import android.os.SystemClock
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.models.domain.ModelGuildMemberListUpdate
import com.discord.panels.PanelState
import com.discord.stores.StoreChannelMembers
import com.discord.widgets.channels.memberlist.WidgetChannelMembersList
import com.discord.widgets.channels.memberlist.adapter.ChannelMembersListViewHolderLoading
import com.github.yutaplug.fixes.Fix
import java.lang.ref.WeakReference

/**
 * Discord loads a server's members in parts, but waits longer than it has to:
 * - It asks for the first ones when the member list is fully open. Here it asks when the list starts to open.
 * - While scrolling, it asks once the list has stood still for a moment. Here it also asks as soon as members that
 *   aren't loaded come on screen.
 * - It shows changes to the list once a second at most, and in a large server they never stop, so members that had
 *   already arrived waited for up to a second. Here those show right away, and other changes still wait.
 */
internal class MemberListSpeedFix :
    Fix(
        "MemberListSpeed",
        "Slow member list",
        "Loads members sooner when you open or scroll a server's member list, mostly in large servers.",
    ) {
    private val scrolling = LoadWhileScrolling()

    override fun start(context: Context) {
        // The untyped one, which Rx calls: Android can inline the typed one into it.
        patcher.patch(
            Class.forName(IS_OPEN).getDeclaredMethod("call", Any::class.java),
            PreHook { call -> if (call.args[0] === PanelState.d.a) call.args[0] = PanelState.c.a },
        )
        patcher.patch(
            WidgetChannelMembersList::class.java.getDeclaredMethod("onViewBoundOrOnResume"),
            Hook { call -> scrolling.follow(call.thisObject as WidgetChannelMembersList) },
        )
        // Runs on the store's thread, once per update from Discord.
        patcher.patch(
            StoreChannelMembers::class.java.getDeclaredMethod(
                "handleGuildMemberListUpdate",
                ModelGuildMemberListUpdate::class.java,
            ),
            Hook { call ->
                val update = call.args[0] as ModelGuildMemberListUpdate
                // A sync is the answer to what the list asked for.
                if (update.operations.any { it is ModelGuildMemberListUpdate.Operation.Sync }) {
                    (call.thisObject as StoreChannelMembers).markChanged()
                }
            },
        )
    }

    override fun stop(context: Context) {
        scrolling.forget()
    }

    /** One for all member lists, so adding it to the same list again doesn't add a second one. */
    private class LoadWhileScrolling : RecyclerView.OnScrollListener() {
        private var screen: WeakReference<WidgetChannelMembersList>? = null
        private var lastAsked = 0L

        fun follow(shown: WidgetChannelMembersList) {
            forget()
            val list = shown.view as? RecyclerView ?: return
            screen = WeakReference(shown)
            list.addOnScrollListener(this)
        }

        fun forget() {
            (screen?.get()?.view as? RecyclerView)?.removeOnScrollListener(this)
            screen = null
        }

        override fun onScrolled(list: RecyclerView, dx: Int, dy: Int) {
            if (dy == 0) return
            val now = SystemClock.uptimeMillis()
            if (now - lastAsked < ASK_EVERY_MS) return
            val newest = list.getChildAt(if (dy > 0) list.childCount - 1 else 0) ?: return
            if (list.getChildViewHolder(newest) !is ChannelMembersListViewHolderLoading) return
            val shown = screen?.get() ?: return
            lastAsked = now
            WidgetChannelMembersList.`access$updateRanges`(shown)
        }
    }

    private companion object {
        /** Discord's function that tells the member list whether its panel is open. */
        const val IS_OPEN =
            "com.discord.widgets.channels.memberlist.WidgetChannelMembersListViewModel\$Companion\$observeStoreState\$isPanelOpenObservable\$1"

        /** Discord closes a connection that sends more than 120 things a minute, so this stays well below that. */
        const val ASK_EVERY_MS = 1000L
    }
}
