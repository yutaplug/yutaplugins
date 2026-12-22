package com.github.yutaplug.fixes.componentsv2

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.api.botuikit.ActionRowComponent
import com.discord.api.channel.Channel
import com.discord.models.message.Message
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemBotComponentRow
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapter
import com.discord.widgets.chat.list.entries.BotUiComponentEntry
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.discord.widgets.chat.list.entries.LoadingEntry
import com.discord.widgets.chat.list.entries.MessageHeaderEntry
import com.discord.widgets.chat.list.entries.ReactionsEntry
import com.discord.widgets.search.results.WidgetSearchResults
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
        patchSearchResults()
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
     * Discord 126.21 calls WidgetChatListModelMessages.getMessageItems with the bot-components flag set to false
     * for search results, so no BotUiComponentEntry rows are created there. Add them for messages with v2 components
     * right before the message's reactions (or end of its section). Display-only because SearchResultAdapterEventHandler
     * ignores component clicks.
     */
    private fun patchSearchResults() {
        val target = try {
            Class.forName("com.discord.widgets.search.results.WidgetSearchResults\$Model\$Companion\$get\$1\$1")
                .declaredMethods
                .firstOrNull {
                    it.name == "invoke" &&
                        it.parameterTypes.size == 10 &&
                        it.returnType == WidgetSearchResults.Model::class.java
                }
        } catch (e: Throwable) {
            logger.warn("Could not find search results model builder: $e")
            null
        } ?: return
        patcher.patch(
            target,
            Hook { call ->
                try {
                    val model = call.result as? WidgetSearchResults.Model ?: return@Hook
                    val entries = model.list as? MutableList<ChatListEntry> ?: return@Hook
                    if (entries.isEmpty()) return@Hook
                    @Suppress("UNCHECKED_CAST")
                    val channels = call.args[6] as? Map<Long, Channel> ?: return@Hook
                    val isCompact = call.args[7] as? Boolean ?: false
                    insertSearchComponents(entries, channels, isCompact)
                } catch (e: Throwable) {
                    logger.error("Could not add components to search results", e)
                }
            },
        )
    }

    private fun insertSearchComponents(
        entries: MutableList<ChatListEntry>,
        channels: Map<Long, Channel>,
        isCompact: Boolean,
    ) {
        var hasV2 = false
        var check = 0
        while (check < entries.size) {
            val entry = entries[check++]
            if (entry is MessageHeaderEntry && entry.message.components?.any { it is V2Component } == true) {
                hasV2 = true
                break
            }
        }
        if (!hasV2) return

        val out = ArrayList<ChatListEntry>(entries.size + 8)
        var pendingMessage: Message? = null
        var pendingInserted = false

        fun flushPending() {
            val message = pendingMessage ?: return
            pendingMessage = null
            if (pendingInserted) return
            val guildId = channels[message.channelId]?.i() ?: 0L
            out.addAll(createBotComponentEntries(message, guildId, isCompact))
        }

        var i = 0
        while (i < entries.size) {
            val entry = entries[i++]
            when (entry) {
                is MessageHeaderEntry -> {
                    flushPending()
                    val msg = entry.message
                    pendingMessage = if (msg.components?.any { it is V2Component } == true) msg else null
                    pendingInserted = false
                }
                is BotUiComponentEntry -> pendingInserted = true
                is ReactionsEntry -> {
                    if (pendingMessage != null && !pendingInserted) {
                        val message = pendingMessage!!
                        val guildId = channels[message.channelId]?.i() ?: 0L
                        out.addAll(createBotComponentEntries(message, guildId, isCompact))
                        pendingInserted = true
                    }
                }
                is LoadingEntry -> flushPending()
            }
            out.add(entry)
        }
        flushPending()
        entries.clear()
        entries.addAll(out)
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
    private fun createBotComponentEntries(message: Message, guildId: Long, isCompact: Boolean): Collection<ChatListEntry> {
        val companion = chatListEntryCompanion ?: return emptyList()
        val method = createBotComponentsMethod ?: return emptyList()
        return method.invoke(companion, message, guildId, null, isCompact) as? Collection<ChatListEntry> ?: emptyList()
    }

    private fun endMargin(view: View): Int {
        val id = Utils.getResId("chat_cell_horizontal_spacing_padding", "dimen")
        return if (id != 0) view.resources.getDimensionPixelSize(id) else 0
    }

    // endregion
}
