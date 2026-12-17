package com.github.yutaplug.fixes.componentsv2

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.api.botuikit.ActionRowComponent
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemBotComponentRow
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapter
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.forwardlook.ForwardLook
import org.json.JSONObject

/**
 * Components v2: the message layouts bots send with the IS_COMPONENTS_V2 flag (sections, text, thumbnails, media
 * galleries, files, separators and containers). Discord 126.21 only knows action rows, buttons and selects, turned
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
            "separators, and boxes with a colored bar, with their buttons, like newer Discord. Link previews made " +
            "the same way show too, and so do shared Checkpoint cards.",
        // Messages already loaded were parsed without the new types; they show once they're loaded again.
        requiresRestart = true,
    ) {
    override val alsoReplaces get() = listOf("ComponentsV2Beta")

    private val linkEmbeds = LinkEmbeds(this)

    override fun start(context: Context) {
        RawComponents.use(this)
        patchRows()
        linkEmbeds.start()
        ForwardedComponents(this).start()
    }

    override fun stop(context: Context) {
        RawComponents.release(this)
        linkEmbeds.stop()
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
        if (components.none { it is V2Component }) return
        val root = row.itemView.findViewById<LinearLayout>(rootId) ?: return

        val discordViews = ArrayList<View>()
        var i = 0
        while (i < root.childCount) discordViews.add(root.getChildAt(i++))
        val indent = ForwardLook.indent(root.context, entry.message)
        val adapter = row.adapter as WidgetChatListAdapter
        val views = V2Views(adapter, row, entry.guildId ?: 0L, entry.message.attachments, root.context, indent)
        val ordered = ArrayList<View>()
        var nextDiscord = 0
        for (component in components) {
            when (component) {
                is V2Component -> views.build(JSONObject(component.json))?.let { ordered.add(it) }
                is ActionRowComponent -> if (nextDiscord < discordViews.size) ordered.add(discordViews[nextDiscord++])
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

    private fun endMargin(view: View): Int {
        val id = Utils.getResId("chat_cell_horizontal_spacing_padding", "dimen")
        return if (id != 0) view.resources.getDimensionPixelSize(id) else 0
    }

    // endregion
}
