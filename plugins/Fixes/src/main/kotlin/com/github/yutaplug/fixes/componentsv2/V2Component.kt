package com.github.yutaplug.fixes.componentsv2

import com.aliucord.utils.GsonUtils
import com.aliucord.utils.GsonUtils.fromJson
import com.discord.api.botuikit.ActionComponent
import com.discord.api.botuikit.Component
import com.discord.api.botuikit.ComponentType
import com.discord.api.botuikit.TextComponent
import org.json.JSONObject

/**
 * A component Discord 126.21 doesn't know (Components v2, form labels and the newer fields), kept as its JSON instead
 * of being dropped. It's an [ActionComponent] of type UNKNOWN: Discord's component mapper then gives it no view and
 * moves on, which keeps its counting of the buttons and selects around it right.
 */
class V2Component(@JvmField val kind: Int = 0, @JvmField val json: String = "") : ActionComponent() {
    override fun getType(): ComponentType = ComponentType.UNKNOWN

    override fun equals(other: Any?): Boolean = other is V2Component && other.json == json

    override fun hashCode(): Int = json.hashCode()

    /**
     * This component as one of Discord's own classes: Discord passes forms to their screen with Java serialization,
     * and Android reads that back with the app's class loader, which can't see this plugin's classes
     * (ClassNotFoundException). [restore] turns it back.
     */
    fun standIn(): TextComponent {
        val stand = JSONObject().put("type", 4).put("custom_id", MARKER + kind).put("value", json)
        return GsonUtils.gsonRestApi.fromJson(stand.toString(), TextComponent::class.java)
    }

    /** A second guard for any other path that serializes it; forms are swapped before they're saved. */
    @Suppress("unused")
    private fun writeReplace(): Any = standIn()

    companion object {
        private const val MARKER = "fixes.v2:"

        /** [component], or the [V2Component] it stood in for when it was saved. */
        fun restore(component: Component): Component {
            if (component !is TextComponent) return component
            val id = component.a() ?: return component
            if (!id.startsWith(MARKER)) return component
            val kind = id.removePrefix(MARKER).toIntOrNull() ?: return component
            return V2Component(kind, component.h() ?: return component)
        }
    }
}
