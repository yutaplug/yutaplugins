package com.github.yutaplug.fixes.jumpbutton

import android.content.Context
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.InsteadHook
import com.discord.stores.StoreStream
import com.discord.widgets.chat.list.WidgetChatList
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapter
import com.discord.widgets.chat.overlay.WidgetChatOverlay
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixChoice
import com.github.yutaplug.fixes.OpenActivities
import com.github.yutaplug.fixes.ThemeUi
import j0.l.e.k
import rx.Observable
import rx.functions.Func2
import rx.subjects.BehaviorSubject
import java.util.concurrent.TimeUnit

/**
 * 126.21 shows the button that jumps to the newest message once 15 rows are below the screen, which is a long way with
 * long messages or images. Here it's how far up you are, in screens.
 *
 * Discord only tells its button about those 15 rows, so the button gets its answer from here instead: from a scroll
 * listener on the chat that says so when you pass the distance, together with Discord's own "the newest messages aren't
 * loaded" (after jumping to an old message), which always shows it.
 */
internal class JumpButtonFix :
    Fix(
        "JumpButton",
        "Jump to bottom button",
        "The button that takes you to the newest message shows up once you're about a screen up, like in newer Discord, " +
            "instead of 15 messages up. You can pick another distance.",
    ) {
    private val distance = FixChoice(
        "jumpButtonDistance",
        "Distance",
        "How far up you have to scroll for the button to show.",
        listOf(
            "Any amount" to "0",
            "Half a screen" to "0.5",
            "1 screen" to "1",
            "2 screens" to "2",
            "3 screens" to "3",
            "5 screens" to "5",
        ),
        "1",
    )

    override val fixChoices get() = listOf(distance)

    private val listId by lazy { Utils.getResId("chat_list_recycler", "id") }

    private var screens = 1f

    /** The channel that's scrolled up past the distance, or 0. */
    private val scrolledUp = BehaviorSubject.l0(0L)

    /** What [scrolledUp] was last told, so it only hears of changes. */
    private var told = 0L

    /** One for every chat: it keeps nothing about them. */
    private val scrolls = object : RecyclerView.OnScrollListener() {
        // Also runs, with no distance, when other rows are on screen after an update or a jump.
        override fun onScrolled(list: RecyclerView, dx: Int, dy: Int) = check(list)
    }

    override fun start(context: Context) {
        screens = choiceOf(distance).toFloatOrNull() ?: 1f
        patcher.patch(
            WidgetChatList::class.java.getDeclaredMethod("onViewBoundOrOnResume"),
            Hook { call -> watch((call.thisObject as Fragment).view?.findViewById(listId) ?: return@Hook) },
        )
        // Runs once per opened channel. The one returning Object is what's called.
        val button = Class.forName("com.discord.widgets.chat.overlay.WidgetChatOverlay\$OldMessageModel\$Companion\$get\$1")
        patcher.patch(
            button.declaredMethods.first { it.name == "call" && it.returnType == Any::class.java },
            InsteadHook { call -> shownIn(call.args[0] as Long) },
        )
        Utils.mainThread.post { if (started) forEachChat(::watch) }
    }

    override fun stop(context: Context) {
        Utils.mainThread.post {
            // Not when it was only restarted, for another distance.
            if (!started) forEachChat { it.removeOnScrollListener(scrolls) }
        }
    }

    private fun shownIn(channelId: Long): Observable<WidgetChatOverlay.OldMessageModel> {
        val hidden = WidgetChatOverlay.OldMessageModel(channelId, false)
        if (channelId <= 0) return k(hidden)
        val shown = Observable.j(
            StoreStream.getMessages().observeIsDetached(channelId),
            // As long as Discord waits too, so it doesn't flicker while a chat opens or jumps.
            scrolledUp.p(WAIT_MS, TimeUnit.MILLISECONDS),
            Func2<Boolean, Long, WidgetChatOverlay.OldMessageModel> { detached, up ->
                WidgetChatOverlay.OldMessageModel(channelId, detached || up == channelId)
            },
        )
        return Observable.m(k(hidden), shown).r()
    }

    private fun watch(list: RecyclerView) {
        list.removeOnScrollListener(scrolls)
        list.addOnScrollListener(scrolls)
        check(list)
    }

    /** Runs on every frame of a scroll, so it only looks at the first and last row on screen. */
    private fun check(list: RecyclerView) {
        val chat = list.adapter as? WidgetChatListAdapter ?: return
        val now = if (isUp(list)) chat.data.channelId else 0L
        if (now == told) return
        told = now
        scrolledUp.onNext(now)
    }

    private fun isUp(list: RecyclerView): Boolean {
        val rows = list.layoutManager as? LinearLayoutManager ?: return false
        // The chat is upside down: row 0 is the newest, at the bottom.
        val lowest = rows.findFirstVisibleItemPosition()
        val highest = rows.findLastVisibleItemPosition()
        if (lowest < 0 || highest < lowest) return false
        val low = rows.findViewByPosition(lowest) ?: return false
        val high = rows.findViewByPosition(highest) ?: return false
        val bottom = list.height - list.paddingBottom
        // How tall the rows further down are isn't known, so they count as tall as the ones on screen are on average.
        val average = (low.bottom - high.top).toFloat() / (highest - lowest + 1)
        val below = low.bottom - bottom + lowest * average
        return below > Math.max(ThemeUi.dp(list.context, SLACK_DP).toFloat(), screens * (bottom - list.paddingTop))
    }

    private inline fun forEachChat(run: (RecyclerView) -> Unit) {
        for (screen in OpenActivities.all()) {
            run(screen.window?.peekDecorView()?.findViewById(listId) ?: continue)
        }
    }

    private companion object {
        const val WAIT_MS = 200L

        /** Less than this is still the bottom. */
        const val SLACK_DP = 8
    }
}
