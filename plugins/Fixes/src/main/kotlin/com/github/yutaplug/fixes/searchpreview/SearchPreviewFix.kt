package com.github.yutaplug.fixes.searchpreview

import android.content.Context
import com.aliucord.Utils
import com.aliucord.patcher.PreHook
import com.discord.api.sticker.BaseSticker
import com.discord.models.message.Message
import com.discord.stores.StoreStream
import com.discord.widgets.chat.pins.WidgetChannelPinnedMessages
import com.discord.widgets.search.results.WidgetSearchResults
import com.github.yutaplug.fixes.Fix
import java.lang.reflect.Method

/**
 * Tapping a search result or a pinned message opens the messages around it on a page of their own ([PreviewPage]), as
 * newer Discord does for search. Discord itself leaves the search or the pins and opens the channel. The methods hooked
 * each run once per tap.
 */
internal class SearchPreviewFix :
    Fix(
        "SearchPreview",
        "Search preview",
        "Tapping a message in search or in a channel's pins shows the messages around it on a page of their own, so " +
            "you don't lose your place. Its Jump to Message button opens the channel.",
    ) {
    override fun start(context: Context) {
        val long = Long::class.javaPrimitiveType!!
        val bool = Boolean::class.javaPrimitiveType!!
        val results = WidgetSearchResults.SearchResultAdapterEventHandler::class.java
        open(
            results,
            results.getDeclaredMethod("onMessageClicked", Message::class.java, bool),
            results.getDeclaredMethod("onMessageAuthorAvatarClicked", Message::class.java, long),
            results.getDeclaredMethod("onMessageAuthorNameClicked", Message::class.java, long),
            results.getDeclaredMethod("onMessageBlockedGroupClicked", Message::class.java),
            results.getDeclaredMethod("onStickerClicked", Message::class.java, BaseSticker::class.java),
        )
        // The only taps that jump to the message there.
        val pins = WidgetChannelPinnedMessages.ChannelPinnedMessagesAdapterEventHandler::class.java
        open(
            pins,
            pins.getDeclaredMethod("onMessageClicked", Message::class.java, bool),
            pins.getDeclaredMethod("onStickerClicked", Message::class.java, BaseSticker::class.java),
        )
    }

    /** Opens the preview from [taps], methods of a list's [handler] that get the message first. */
    private fun open(handler: Class<*>, vararg taps: Method) {
        val screen = handler.getDeclaredField("context").apply { isAccessible = true }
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
