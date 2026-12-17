package com.github.yutaplug.fixes.searchpreview

import androidx.fragment.app.FragmentManager
import com.discord.api.channel.Channel
import com.discord.models.message.Message
import com.discord.stores.StoreStream
import com.discord.widgets.chat.WidgetUrlActions
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapter
import com.discord.widgets.user.usersheet.WidgetUserSheet
import com.github.yutaplug.fixes.searchmenu.SearchMessageMenuFix
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy

/**
 * What taps in the preview do: profiles, links' menus and blocked messages work as in the chat, and holding a message
 * opens its menu while the Message menu in search option is on. The rest of the chat's about thirty events (reactions,
 * buttons, ...) need the channel to be open, and do nothing here, like in search.
 */
internal class PreviewTaps(
    private val channel: Channel,
    private val manager: FragmentManager,
    private val openThread: (Channel) -> Unit,
) : InvocationHandler {
    fun listener() = Proxy.newProxyInstance(
        WidgetChatListAdapter.EventHandler::class.java.classLoader,
        arrayOf(WidgetChatListAdapter.EventHandler::class.java),
        this,
    ) as WidgetChatListAdapter.EventHandler

    override fun invoke(proxy: Any, method: Method, args: Array<out Any?>?): Any? {
        when (method.name) {
            "equals" -> return proxy === args?.get(0)
            "hashCode" -> return System.identityHashCode(proxy)
            "toString" -> return "PreviewTaps"
            "onMessageAuthorAvatarClicked", "onMessageAuthorNameClicked", "onMessageAuthorLongClicked" ->
                showAuthor(args!![0] as Message)
            "onUserMentionClicked" -> showUser(args!![0] as Long)
            "onMessageLongClicked" ->
                SearchMessageMenuFix.current?.openMenu(args!![0] as Message, args[1] as CharSequence, manager)
            "onMessageBlockedGroupClicked" -> StoreStream.getChat().toggleBlockedMessageGroup((args!![0] as Message).id)
            "onUrlLongClicked" -> WidgetUrlActions.launch(manager, args!![0] as String)
            "onThreadClicked" -> openThread(args!![0] as Channel)
        }
        // The one event that answers: whether a file's download was taken care of.
        return if (method.returnType == Boolean::class.javaPrimitiveType) false else null
    }

    private fun showAuthor(message: Message) {
        // Webhooks have no profile.
        if (!message.isWebhook) message.author?.let { showUser(it.id) }
    }

    private fun showUser(id: Long) = WidgetUserSheet.show(id, channel.k(), manager, channel.i().takeIf { it != 0L })
}
