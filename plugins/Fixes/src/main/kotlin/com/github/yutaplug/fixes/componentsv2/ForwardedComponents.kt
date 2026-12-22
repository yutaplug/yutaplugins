package com.github.yutaplug.fixes.componentsv2

import com.aliucord.patcher.Hook
import com.discord.api.botuikit.ActionRowComponent
import com.discord.api.botuikit.ButtonComponent
import com.discord.api.botuikit.Component
import com.discord.api.botuikit.SelectComponent
import com.github.yutaplug.fixes.Fix
import org.json.JSONArray
import org.json.JSONObject
import java.lang.reflect.Field
import com.discord.api.message.Message as ApiMessage
import com.discord.models.message.Message as ChatMessage

/**
 * Components in forwarded messages. Aliucord shows a forward by copying the original message's text, embeds,
 * attachments and stickers (from its `message_snapshots`) into the forwarding message, but not its components, so a
 * forwarded bot message lost its buttons and its Components v2 layout. They're copied over here too.
 *
 * Their buttons and menus are shown greyed out, as newer Discord does: a tap would send the interaction for the
 * forwarding message, which the bot never sent, so it could only fail. Link buttons still open their link.
 */
internal class ForwardedComponents(private val fix: Fix) {
    private var apiSnapshots: Field? = null
    private var chatSnapshots: Field? = null
    private val chatComponents by lazy { field(ChatMessage::class.java, "components") }

    fun start() {
        // Added by Aliucord's patched base app; an older one has no forwards to show.
        apiSnapshots = optionalField(ApiMessage::class.java, "messageSnapshots") ?: return
        chatSnapshots = optionalField(ChatMessage::class.java, "messageSnapshots") ?: return

        fix.patcher.patch(
            ChatMessage::class.java.getDeclaredConstructor(ApiMessage::class.java),
            Hook { call ->
                try {
                    val original = firstSnapshot(apiSnapshots!!.get(call.args[0])) ?: return@Hook
                    val components = original.h()
                    if (components.isNullOrEmpty()) return@Hook
                    chatComponents.set(call.thisObject, viewOnly(components))
                } catch (e: Throwable) {
                    fix.logger.error("Could not show a forwarded message's components", e)
                }
            },
        )
        // An edit or embed update of the forward carries the forwarding message's own (empty) components; keep the
        // original's. Other changes (reactions, ...) go through copy(), which keeps them already.
        fix.patcher.patch(
            ChatMessage::class.java.getDeclaredMethod("merge", ApiMessage::class.java),
            Hook { call ->
                try {
                    val old = call.thisObject as ChatMessage
                    if (firstSnapshot(chatSnapshots!!.get(old)) == null) return@Hook
                    val merged = call.result as ChatMessage? ?: return@Hook
                    chatComponents.set(merged, old.components)
                } catch (e: Throwable) {
                    fix.logger.error("Could not keep a forwarded message's components", e)
                }
            },
        )
    }

    /** The forwarded message from a `messageSnapshots` list (a list of `MessageSnapshot`s, each holding one). */
    private fun firstSnapshot(list: Any?): ApiMessage? {
        val snapshot = (list as? List<*>)?.firstOrNull() ?: return null
        return snapshot.javaClass.getField("message").get(snapshot) as ApiMessage?
    }

    // region greying out

    private val disabledButton by lazy { field(ButtonComponent::class.java, "disabled") }
    private val buttonStyle by lazy { field(ButtonComponent::class.java, "style") }
    private val disabledSelect by lazy { field(SelectComponent::class.java, "disabled") }
    private val rowItems by lazy { field(ActionRowComponent::class.java, "components") }

    /** [components] with their buttons and menus disabled. They belong to the snapshot alone, so they're changed in place. */
    private fun viewOnly(components: List<Component>): List<Component> = components.map { component ->
        when (component) {
            is V2Component -> V2Component(component.kind, disableIn(JSONObject(component.json)).toString())
            is ActionRowComponent -> {
                (rowItems.get(component) as List<*>?)?.let { items ->
                    @Suppress("UNCHECKED_CAST")
                    rowItems.set(component, viewOnly(items.filterIsInstance<Component>()))
                }
                component
            }
            is ButtonComponent -> {
                if ((buttonStyle.get(component) as Enum<*>?)?.name != "LINK") disabledButton.set(component, true)
                component
            }
            is SelectComponent -> {
                disabledSelect.set(component, true)
                component
            }
            else -> component
        }
    }

    /** The same in a component's JSON, through sections' accessories and everything that holds other components. */
    private fun disableIn(json: JSONObject): JSONObject {
        when (json.optInt("type")) {
            BUTTON -> if (json.optInt("style") != LINK_STYLE) json.put("disabled", true)
            V2Views.MENU_ACTION -> if (json.optInt("style") != OverflowMenuSheet.LINK) json.put("disabled", true)
            STRING_SELECT, USER_SELECT, ROLE_SELECT, MENTIONABLE_SELECT, CHANNEL_SELECT -> json.put("disabled", true)
        }
        json.optJSONObject("accessory")?.let { disableIn(it) }
        // Rows, containers; collapsibles; overflow menus.
        disableAll(json.optJSONArray("components"))
        disableAll(json.optJSONArray("items"))
        disableAll(json.optJSONArray("groups"))
        return json
    }

    private fun disableAll(list: JSONArray?) {
        list ?: return
        var index = 0
        while (index < list.length()) list.optJSONObject(index++)?.let { disableIn(it) }
    }

    // endregion

    private fun field(owner: Class<*>, name: String): Field = owner.getDeclaredField(name).apply { isAccessible = true }

    private fun optionalField(owner: Class<*>, name: String): Field? = try {
        field(owner, name)
    } catch (_: NoSuchFieldException) {
        null
    }

    private companion object {
        const val BUTTON = 2
        const val STRING_SELECT = 3
        const val USER_SELECT = 5
        const val ROLE_SELECT = 6
        const val MENTIONABLE_SELECT = 7
        const val CHANNEL_SELECT = 8
        const val LINK_STYLE = 5
    }
}
