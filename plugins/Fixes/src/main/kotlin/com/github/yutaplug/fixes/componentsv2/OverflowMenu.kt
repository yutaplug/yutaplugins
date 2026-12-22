package com.github.yutaplug.fixes.componentsv2

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CompoundButton
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.utils.GsonUtils
import com.aliucord.utils.GsonUtils.fromJson
import com.aliucord.widgets.BottomSheet
import com.discord.api.botuikit.ComponentEmoji
import com.discord.api.botuikit.ComponentType
import com.discord.restapi.RestAPIParams
import com.discord.utilities.uri.UriHandler
import com.discord.widgets.botuikit.views.ComponentViewUtils
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.ThemeUi
import org.json.JSONObject
import java.lang.reflect.Modifier

/**
 * What an overflow menu (type 25, the "..." button between a message's buttons) opens: its actions in their groups,
 * as rows of Discord's select menu sheet. [onPick] gets the custom id of the tapped one; links open by themselves.
 */
internal class OverflowMenuSheet(
    private val menu: JSONObject? = null,
    private val onPick: ((String) -> Unit)? = null,
) : BottomSheet() {
    override fun onViewCreated(view: View, bundle: Bundle?) {
        super.onViewCreated(view, bundle)
        val groups = menu?.optJSONArray("groups")
        if (groups == null) {
            // Android brought the sheet back without its menu (after the app was closed in the background).
            dismiss()
            return
        }
        val context = requireContext()
        try {
            var index = 0
            while (index < groups.length()) {
                val group = groups.optJSONObject(index++) ?: continue
                textOf(group, "label")?.let { addView(groupLabel(context, it)) }
                val items = group.optJSONArray("components") ?: continue
                var at = 0
                while (at < items.length()) {
                    val item = items.optJSONObject(at++) ?: continue
                    if (item.optInt("type") != V2Views.MENU_ACTION) continue
                    // A line between groups only.
                    addView(row(context, item, line = at == items.length() && index < groups.length()))
                }
            }
        } catch (e: Throwable) {
            Logger("Fixes/ComponentsV2").error("Could not show a message's menu", e)
            dismiss()
        }
    }

    /** A group's title: the emoji picker's section header, without its background and capitals. */
    private fun groupLabel(context: Context, label: String): View {
        val view = inflate(context, "expression_picker_header_item") as TextView
        view.background = null
        view.isAllCaps = false
        val side = ThemeUi.dp(context, 16)
        view.setPadding(side, ThemeUi.dp(context, 12), side, ThemeUi.dp(context, 4))
        view.text = label
        return view
    }

    private fun row(context: Context, item: JSONObject, line: Boolean): View {
        val row = inflate(context, "widget_select_component_bottom_sheet_item")
        fun <T : View> part(name: String): T = row.findViewById(Utils.getResId("select_component_sheet_item_$name", "id"))
        val style = item.optInt("style", 1)
        val description = textOf(item, "description")
        part<TextView>("title").apply {
            text = item.optString("label")
            if (style == DANGER) setTextColor(ContextCompat.getColor(context, Utils.getResId("status_red", "color")))
            // Without a line under it, the title keeps the row's height on its own.
            if (description == null) setPadding(paddingLeft, paddingTop, paddingRight, paddingTop)
        }
        part<TextView>("description").apply {
            text = description
            visibility = if (description == null) View.GONE else View.VISIBLE
        }
        val emoji = item.optJSONObject("emoji")?.let {
            GsonUtils.gsonRestApi.fromJson(it.toString(), ComponentEmoji::class.java)
        }
        ComponentViewUtils.INSTANCE.setEmojiOrHide(part<SimpleDraweeView>("icon"), emoji, true)
        part<CompoundButton>("selected").apply {
            if (style == LINK) {
                // The link arrow of Discord's link buttons, in the place of the row's checkbox.
                setButtonDrawable(Utils.getResId("ic_launch_24dp", "drawable"))
                buttonTintList = ColorStateList.valueOf(ThemeUi.color(context, "colorInteractiveNormal", Color.GRAY))
            } else {
                visibility = View.GONE
            }
        }
        part<View>("divider").visibility = if (line) View.VISIBLE else View.GONE
        part<View>("divider_icon").visibility = View.GONE
        if (item.optBoolean("disabled", false)) {
            row.isEnabled = false
            row.alpha = 0.5f
        } else {
            row.setOnClickListener {
                if (style == LINK) {
                    // As Discord's link buttons open theirs.
                    textOf(item, "url")?.let { url -> UriHandler.handleOrUntrusted(it.context, url, null) }
                } else {
                    textOf(item, "custom_id")?.let { id -> onPick?.invoke(id) }
                }
                dismiss()
            }
        }
        return row
    }

    private fun inflate(context: Context, layout: String): View =
        LayoutInflater.from(context).inflate(Utils.getResId(layout, "layout"), view as? ViewGroup, false)

    private fun textOf(json: JSONObject, name: String): String? =
        if (json.isNull(name)) null else json.optString(name).takeIf { it.isNotEmpty() }

    companion object {
        private const val DANGER = 2
        const val LINK = 3

        /** What's sent for a picked action: the same as for a button, with the type of a menu action (26). */
        fun interactionData(customId: String): RestAPIParams.ComponentInteractionData =
            RestAPIParams.ComponentInteractionData.ButtonComponentInteractionData(menuActionType, customId)

        /**
         * A [ComponentType] numbered 26. Discord's enum ends at 4 and writes only that number into the request, so
         * this lets a picked action go through Discord's own sending step, with its loading state and errors.
         */
        private val menuActionType: ComponentType by lazy {
            val unsafe = Class.forName("sun.misc.Unsafe")
            val instance = unsafe.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
            val type = unsafe.getMethod("allocateInstance", Class::class.java)
                .invoke(instance, ComponentType::class.java) as ComponentType
            ComponentType::class.java.declaredFields
                .first { it.type == Integer.TYPE && !Modifier.isStatic(it.modifiers) }
                .apply { isAccessible = true }
                .set(type, V2Views.MENU_ACTION)
            type
        }
    }
}
