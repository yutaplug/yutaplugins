package com.github.yutaplug.fixes.searchpreview

import android.content.Context
import com.aliucord.Utils
import com.aliucord.patcher.PreHook
import com.discord.api.sticker.BaseSticker
import com.discord.models.message.Message
import com.discord.stores.StoreStream
import com.discord.widgets.search.results.WidgetSearchResults
import com.github.yutaplug.fixes.Fix
import java.lang.reflect.Method

/**
 * Tapping a search result opens the messages around it on a page of their own ([PreviewPage]), as in newer Discord.
 * Discord itself leaves the search and opens the channel. The methods hooked each run once per tap.
 */
internal class SearchPreviewFix :
    Fix(
        "SearchPreview",
        "Search preview",
        "Tapping a message in search shows the messages around it on a page of their own, so you don't lose your " +
            "search. Its Jump to Message button opens the channel.",
    ) {
    override fun start(context: Context) {
        val results = WidgetSearchResults.SearchResultAdapterEventHandler::class.java
        val screen = results.getDeclaredField("context").apply { isAccessible = true }
        val long = Long::class.javaPrimitiveType!!
        val taps = listOf<Method>(
            results.getDeclaredMethod("onMessageClicked", Message::class.java, Boolean::class.javaPrimitiveType!!),
            results.getDeclaredMethod("onMessageAuthorAvatarClicked", Message::class.java, long),
            results.getDeclaredMethod("onMessageAuthorNameClicked", Message::class.java, long),
            results.getDeclaredMethod("onMessageBlockedGroupClicked", Message::class.java),
            results.getDeclaredMethod("onStickerClicked", Message::class.java, BaseSticker::class.java),
        )
        for (tap in taps) {
            patcher.patch(
                tap,
                PreHook { call ->
                    val message = call.args[0] as Message
                    // Discord jumps to it when its channel isn't known here, like a thread that was left.
                    if (StoreStream.getChannels().getChannel(message.channelId) == null) return@PreHook
                    Utils.openPageWithProxy(screen.get(call.thisObject) as Context, PreviewPage(message.channelId, message.id))
                    call.result = null
                },
            )
        }
    }

    override fun stop(context: Context) {}
}
