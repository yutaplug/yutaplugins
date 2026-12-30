package com.github.yutaplug.fixes.componentsv2

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.api.botuikit.ActionRowComponent
import com.discord.api.channel.Channel
import com.discord.models.guild.Guild
import com.discord.models.message.Message
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemBotComponentRow
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapter
import com.discord.widgets.chat.list.entries.BotUiComponentEntry
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.discord.widgets.chat.list.entries.DividerEntry
import com.discord.widgets.chat.list.entries.LoadingEntry
import com.discord.widgets.chat.list.entries.MentionFooterEntry
import com.discord.widgets.chat.list.entries.MessageEntry
import com.discord.widgets.chat.list.entries.MessageHeaderEntry
import com.discord.widgets.chat.list.entries.ReactionsEntry
import com.discord.widgets.chat.list.entries.ThreadEmbedEntry
import com.discord.widgets.chat.pins.WidgetChannelPinnedMessages
import com.discord.widgets.search.results.WidgetSearchResults
import com.discord.widgets.user.WidgetUserMentions
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.forwardlook.ForwardLook
import org.json.JSONObject

/**
 * Components v2: the message layouts bots send with the IS_COMPONENTS_V2 flag (sections, text, thumbnails, media
 * galleries, files, separators, containers, collapsibles and overflow menus). Discord 126.21 only knows action rows, buttons and selects, turned
 * every other component into an empty "unknown" one, and showed nothing.
 * - Parsing: the new types keep their JSON ([RawComponents]) instead of being dropped.
 * - Drawing: a message's component row is rebuilt in the message's own order, with Discord's views for its action
 *   rows and [V2Views] (built from 126.21's own layouts) for the rest.
 * - Link previews made of components (embeds of type `components`): drawn the same way ([LinkEmbeds]).
 * - Forwarded messages: the original message's components are copied into the forward ([ForwardedComponents]).
 */
internal class ComponentsV2Fix :
    Fix(
        "ComponentsV2",
        "Bot message layouts",
        "Shows the newer layouts bots send messages with (Components v2): text, images and galleries, files, " +
            "separators, boxes with a colored bar and parts that open and close, with their buttons and menus, like " +
            "newer Discord. Link previews made " +
            "the same way show too, and so do shared Checkpoint cards.",
        // Messages already loaded were parsed without the new types; they show once they're loaded again.
        requiresRestart = true,
    ) {
    override val alsoReplaces get() = listOf("ComponentsV2Beta")

    private val linkEmbeds = LinkEmbeds(this)

    override fun start(context: Context) {
        RawComponents.use(this)
        patchRows()
        patchOtherLists()
        linkEmbeds.start()
        ForwardedComponents(this).start()
    }

    override fun stop(context: Context) {
        RawComponents.release(this)
        linkEmbeds.stop()
        Collapsibles.clear()
    }

    // region drawing

    private val rootId by lazy { Utils.getResId("chat_list_adapter_item_component_root", "id") }

    private fun patchRows() {
        patcher.patch(
            WidgetChatListAdapterItemBotComponentRow::class.java.getDeclaredMethod(
                "onConfigure",
                Integer.TYPE,
                ChatListEntry::class.java,
            ),
            Hook { call ->
                val row = call.thisObject as WidgetChatListAdapterItemBotComponentRow
                try {
                    rebuild(row)
                    jumpOnTap(row)
                } catch (e: Throwable) {
                    logger.error("Could not draw a message's components", e)
                }
            },
        )
    }

    /** Puts the row's components in the message's order: Discord's action row views, and ours for the rest. */
    private fun rebuild(row: WidgetChatListAdapterItemBotComponentRow) {
        val entry = row.entry
        val components = entry.message.components ?: return
        if (components.none { it is V2Component || (it is ActionRowComponent && V2Views.hasMenu(it)) }) return
        val root = row.itemView.findViewById<LinearLayout>(rootId) ?: return

        val discordViews = ArrayList<View>()
        var i = 0
        while (i < root.childCount) discordViews.add(root.getChildAt(i++))
        val indent = ForwardLook.indent(root.context, entry.message)
        val adapter = row.adapter as WidgetChatListAdapter
        val message = entry.message
        val views = V2Views(adapter, row, entry.guildId ?: 0L, message.attachments, root.context, indent, message.id) { index, customId ->
            // As the row sends a button's tap, but as a menu action.
            adapter.onBotUiComponentClicked(entry.applicationId, message.id, message.flags, index, OverflowMenuSheet.interactionData(customId))
        }
        val ordered = ArrayList<View>()
        var nextDiscord = 0
        for (component in components) {
            when (component) {
                is V2Component -> views.build(JSONObject(component.json))?.let { ordered.add(it) }
                is ActionRowComponent -> if (nextDiscord < discordViews.size) {
                    val view = discordViews[nextDiscord++]
                    views.addMenus(view, component)
                    ordered.add(view)
                }
            }
        }
        root.removeAllViews()
        var first = true
        for (view in ordered) {
            (view.parent as? android.view.ViewGroup)?.removeView(view)
            if (view.layoutParams !is LinearLayout.LayoutParams) {
                view.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            }
            if (view.tag == V2Views.OURS) {
                val params = view.layoutParams as LinearLayout.LayoutParams
                if (!first) params.topMargin = views.dp(4)
                // Off the screen's edge, like embeds.
                if (params.marginEnd == 0) params.marginEnd = endMargin(root)
            }
            first = false
            root.addView(view)
        }
    }

    /**
     * Discord makes the rows of search, mentions (also with bookmarks and reminders in it) and pins with its
     * `showBotComponents` off, so a message that's only a layout had just its author there. Its row is added to each
     * list as Discord makes it. Buttons do nothing there: those lists ignore them.
     */
    private fun patchOtherLists() {
        // Where each list's function has the channels (or, in pins, the server) and whether emojis are animated.
        patchList(WidgetSearchResults.Model::class.java, 6, 7)
        patchList(WidgetUserMentions.Model::class.java, 2, 8)
        patchList(WidgetChannelPinnedMessages.Model::class.java, 7, 5)
    }

    private fun patchList(model: Class<out WidgetChatListAdapter.Data>, place: Int, animated: Int) {
        try {
            // The function that turns the messages into the list's rows. Its other `invoke` only calls this one.
            val make = Class.forName("${model.name}\$Companion\$get\$1\$1").declaredMethods
                .first { it.name == "invoke" && it.returnType == model }
            patcher.patch(
                make,
                Hook { call ->
                    try {
                        val made = call.result as? WidgetChatListAdapter.Data ?: return@Hook
                        addLayouts(made.list, call.args[place], call.args[animated] as Boolean)
                    } catch (e: Throwable) {
                        logger.error("Could not add bot message layouts to ${model.name}", e)
                    }
                },
            )
        } catch (e: Throwable) {
            logger.error("Could not find what makes the rows of ${model.name}", e)
        }
    }

    /** Adds the missing layout rows to [entries], where chat has them: before the message's reactions and thread. */
    private fun addLayouts(entries: List<ChatListEntry>, place: Any?, animated: Boolean) {
        if (entries.none { it is MessageEntry && hasLayout(it.message) }) return
        val out = ArrayList<ChatListEntry>(entries.size + 8)
        var waiting: Message? = null

        fun addWaiting() {
            val message = waiting ?: return
            waiting = null
            val guildId = when (place) {
                is Map<*, *> -> (place[message.channelId] as? Channel)?.i()
                is Guild -> place.id
                else -> null
            }
            out.addAll(createBotComponentEntries(message, guildId ?: 0L, animated))
        }

        for (entry in entries) {
            when (entry) {
                is MessageEntry -> {
                    addWaiting()
                    waiting = entry.message.takeIf(::hasLayout)
                }
                // It's there already.
                is BotUiComponentEntry -> waiting = null
                is ReactionsEntry, is ThreadEmbedEntry, is MessageHeaderEntry, is DividerEntry, is LoadingEntry,
                is MentionFooterEntry,
                -> addWaiting()
            }
            out.add(entry)
        }
        addWaiting()
        @Suppress("UNCHECKED_CAST")
        (entries as MutableList<ChatListEntry>).apply {
            clear()
            addAll(out)
        }
    }

    private fun hasLayout(message: Message): Boolean = message.components?.any { it is V2Component } == true

    /** Outside of chat, a tap on a message jumps to it, also on its embeds. Discord's row for components has no tap. */
    private fun jumpOnTap(row: WidgetChatListAdapterItemBotComponentRow) {
        val adapter = row.adapter as WidgetChatListAdapter
        when (adapter.data) {
            is WidgetSearchResults.Model, is WidgetUserMentions.Model, is WidgetChannelPinnedMessages.Model ->
                row.itemView.setOnClickListener { adapter.eventHandler.onMessageClicked(row.entry.message, false) }
        }
    }

    private val chatListEntryCompanion by lazy {
        ChatListEntry::class.java.getDeclaredField("Companion").apply { isAccessible = true }.get(null)
    }

    private val createBotComponentsMethod by lazy {
        chatListEntryCompanion!!.javaClass.declaredMethods.firstOrNull {
            it.name == "createBotComponentEntries" && it.parameterTypes.size == 4
        }?.apply { isAccessible = true }
    }

    @Suppress("UNCHECKED_CAST")
    private fun createBotComponentEntries(message: Message, guildId: Long, animated: Boolean): Collection<ChatListEntry> {
        val companion = chatListEntryCompanion ?: return emptyList()
        val method = createBotComponentsMethod ?: return emptyList()
        return method.invoke(companion, message, guildId, null, animated) as? Collection<ChatListEntry> ?: emptyList()
    }

    private fun endMargin(view: View): Int {
        val id = Utils.getResId("chat_cell_horizontal_spacing_padding", "dimen")
        return if (id != 0) view.resources.getDimensionPixelSize(id) else 0
    }

    // endregion
}
