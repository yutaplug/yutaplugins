package com.github.yutaplug.fixes.componentsv2

import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.constraintlayout.widget.ConstraintLayout
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.api.botuikit.SelectItem
import com.discord.api.message.embed.MessageEmbed
import com.discord.widgets.botuikit.views.ComponentActionListener
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemEmbed
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.discord.widgets.chat.list.entries.EmbedEntry
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.GsonFields
import com.github.yutaplug.fixes.forwardlook.ForwardLook
import com.github.yutaplug.fixes.parsedExtras
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.internal.bind.ReflectiveTypeAdapterFactory
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter
import org.json.JSONArray
import org.json.JSONObject

/**
 * Link previews made of components (embeds of type `components`): websites can now describe their preview with the
 * same parts as Components v2 (a container with text, a thumbnail, link buttons...). 126.21 drops the embed's
 * `components` and shows an empty card; this keeps them and draws them with [V2Views] in the card's place.
 */
internal class LinkEmbeds(private val fix: Fix) {
    private val gson = Gson()

    /** Each embed's components, by the embed 126.21 read. */
    private val components: MutableMap<MessageEmbed, JSONArray> = parsedExtras(1000)

    /**
     * Teaches Gson's embed adapter the `components` field 126.21 doesn't have (see [GsonFields]). Made on first use:
     * this class is created with its fix, before Fixes gives the fix its logger.
     */
    private val json by lazy {
        GsonFields(fix.logger, { names -> names.containsAll(EMBED_NAMES) }) { fields ->
            fields["components"] = ComponentsField()
        }
    }

    private val drawnTag = "fixes.linkEmbed"

    fun start() {
        json.start(fix.patcher)
        patchEmbeds()
    }

    fun stop() {
        json.stop()
        components.clear()
    }

    /** An embed's `components`, kept for [draw]; also written back, since Discord's message cache on disk uses it. */
    private inner class ComponentsField : ReflectiveTypeAdapterFactory.a("components", true, true) {
        override fun a(reader: JsonReader, value: Any) {
            // Read as JSON text: Discord's Gson has JsonElement's accessors renamed.
            val raw = gson.d<JsonElement>(reader, JsonElement::class.java)?.toString() ?: return
            val embed = value as? MessageEmbed ?: return
            if (!raw.startsWith("[")) return
            try {
                JSONArray(raw).takeIf { it.length() > 0 }?.let { components[embed] = numbered(it) }
            } catch (e: Exception) {
                fix.logger.error("Could not read a link preview's components", e)
            }
        }

        override fun b(writer: JsonWriter, value: Any) {
            val parts = components[value as? MessageEmbed ?: return] ?: return
            gson.n(gson.f(parts.toString(), JsonElement::class.java), writer)
        }

        override fun c(value: Any) = (value as? MessageEmbed)?.let { components[it] } != null
    }

    private fun patchEmbeds() {
        val cardId = Utils.getResId("chat_list_item_embed_container_card", "id")
        fix.patcher.patch(
            WidgetChatListAdapterItemEmbed::class.java.getDeclaredMethod("onConfigure", Integer.TYPE, ChatListEntry::class.java),
            Hook { call ->
                val item = call.thisObject as WidgetChatListAdapterItemEmbed
                val root = item.itemView as? ConstraintLayout ?: return@Hook
                val card = root.findViewById<View>(cardId) ?: return@Hook
                // A view this fix put in for the embed shown here before.
                root.findViewWithTag<View>(drawnTag)?.let {
                    root.removeView(it)
                    card.visibility = View.VISIBLE
                }
                val entry = call.args[1] as? EmbedEntry ?: return@Hook
                val parts = components[entry.embed] ?: return@Hook
                try {
                    draw(item, root, card, entry, parts)
                } catch (e: Throwable) {
                    fix.logger.error("Could not show a link preview", e)
                }
            },
        )
    }

    /** The components in the card's place, with its margins. */
    private fun draw(item: WidgetChatListAdapterItemEmbed, root: ConstraintLayout, card: View, entry: EmbedEntry, parts: JSONArray) {
        val indent = ForwardLook.indent(root.context, entry.message)
        val views = V2Views(item.adapter, NoInteractions, entry.guildId, entry.message.attachments, root.context, indent, entry.message.id)
        val column = LinearLayout(root.context)
        column.orientation = LinearLayout.VERTICAL
        column.tag = drawnTag
        var index = 0
        while (index < parts.length()) {
            val json = parts.optJSONObject(index++) ?: continue
            val view = views.build(json) ?: continue
            (view.parent as? ViewGroup)?.removeView(view)
            val params = view.layoutParams as? LinearLayout.LayoutParams
                ?: LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            // The card's place already keeps off the screen's edge.
            params.marginEnd = 0
            if (column.childCount > 0) params.topMargin = views.dp(4)
            column.addView(view, params)
        }
        if (column.childCount == 0) return
        val params = ConstraintLayout.LayoutParams(card.layoutParams as ConstraintLayout.LayoutParams)
        card.visibility = View.GONE
        root.addView(column, params)
    }

    /** Link previews only have link buttons, which open their link themselves. */
    private object NoInteractions : ComponentActionListener {
        override fun onButtonComponentClick(i: Int, str: String) {}

        override fun onSelectComponentClick(
            i: Int,
            str: String,
            str2: String?,
            list: List<SelectItem>,
            list2: List<SelectItem>,
            i2: Int,
            i3: Int,
            z2: Boolean,
        ) {}
    }

    private companion object {
        val EMBED_NAMES = setOf("title", "description", "url", "fields", "footer", "thumbnail", "provider")

        /** Component types by name, for previews that name them (`kind`) instead of numbering them (`type`). */
        val TYPES = mapOf(
            "action_row" to 1, "button" to 2, "string_select" to 3, "text_input" to 4, "user_select" to 5,
            "role_select" to 6, "mentionable_select" to 7, "channel_select" to 8, "section" to 9, "text_display" to 10,
            "thumbnail" to 11, "media_gallery" to 12, "file" to 13, "separator" to 14, "container" to 17,
        )

        /** [list] with a numbered `type` on every component in it, however deep. */
        fun numbered(list: JSONArray): JSONArray {
            var index = 0
            while (index < list.length()) list.optJSONObject(index++)?.let { numbered(it) }
            return list
        }

        private fun numbered(component: JSONObject) {
            if (!component.has("type")) TYPES[component.optString("kind")]?.let { component.put("type", it) }
            component.optJSONArray("components")?.let { numbered(it) }
            component.optJSONObject("accessory")?.let { numbered(it) }
        }
    }
}
