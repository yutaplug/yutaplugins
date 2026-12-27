package com.github.yutaplug.fixes.profilepickers

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aliucord.Utils
import com.discord.app.AppBottomSheet
import com.discord.stores.StoreStream
import com.discord.widgets.settings.profile.WidgetEditUserOrGuildMemberProfile
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.profilestyles.NamePainter

/** The four rows under "About me" in the User Profile settings: what you wear now, and a sheet to change each. */
internal class ProfileRows private constructor(private val screen: WidgetEditUserOrGuildMemberProfile, list: LinearLayout) {
    private val context: Context = list.context
    private val box = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        tag = TAG
        // Room to scroll the last row above the page's round Save button.
        setPadding(0, 0, 0, ThemeUi.dp(context, 80))
    }

    private val portrait = PickerViews.Portrait(context, 40, animated = false)
    private val decorationName = PickerViews.line(context, "")
    private val nameplateName = PickerViews.line(context, "")
    private val name = PickerViews.line(context, "")
    private val tagHint = PickerViews.line(context, "Select a Server Tag")
    private val chip = PickerViews.Chip(context)
    private val plate: PickerViews.Plate

    init {
        val picture = LinearLayout.LayoutParams(ThemeUi.dp(context, 48), ThemeUi.dp(context, 48)).apply { marginEnd = ThemeUi.dp(context, 16) }
        portrait.layoutParams = picture
        section("Avatar Decoration", row(portrait, decorationName)) { ItemSheet(ItemKind.DECORATION) }
        plate = PickerViews.Plate(context, HEIGHT, row(nameplateName))
        section("Nameplate", plate) { ItemSheet(ItemKind.NAMEPLATE) }
        section("Display Name Style", row(name), nitro = true) { NameStyleSheet() }
        chip.layoutParams = LinearLayout.LayoutParams(PickerViews.WRAP, PickerViews.WRAP)
        tagHint.layoutParams = LinearLayout.LayoutParams(PickerViews.WRAP, PickerViews.WRAP)
        section("Server Tag", row(tagHint, chip)) { ServerTagSheet() }
        list.addView(box, LinearLayout.LayoutParams(PickerViews.MATCH, PickerViews.WRAP))
    }

    fun show(worn: Worn, owned: OwnedItems?) {
        portrait.wear(worn.decoration)
        decorationName.text = nameOf(ItemKind.DECORATION, worn, owned)
        plate.wear(worn.nameplate)
        nameplateName.text = nameOf(ItemKind.NAMEPLATE, worn, owned)
        StoreStream.getUsers().me?.let { name.text = PickerViews.displayName(it) }
        NamePainter.paint(name, worn.style?.look())
        tagHint.visibility = if (worn.tag == null) View.VISIBLE else View.GONE
        chip.show(worn.tag)
    }

    private fun nameOf(kind: ItemKind, worn: Worn, owned: OwnedItems?): String {
        val item = kind.of(worn) ?: return "None"
        return owned?.nameOf(kind, item) ?: ""
    }

    fun remove() {
        (box.parent as? ViewGroup)?.removeView(box)
    }

    private fun section(title: String, content: View, nitro: Boolean = false, sheet: () -> AppBottomSheet) {
        box.addView(PickerViews.header(context, title).also { if (nitro) addNitroWheel(it) })
        val card = PickerViews.card(context)
        val tap = View(context).apply {
            background = PickerViews.ripple(context)
            contentDescription = title
            setOnClickListener {
                val manager = screen.parentFragmentManager
                when {
                    // Until Discord said who you are there's nothing to change.
                    ProfilePickersFix.active?.worn == null -> {}
                    nitro && !StyleNitro.isThere() -> StyleNitro.offer(manager)
                    else -> sheet().show(manager, SHEET)
                }
            }
        }
        card.addView(content, ViewGroup.LayoutParams(PickerViews.MATCH, ThemeUi.dp(context, HEIGHT)))
        card.addView(tap, ViewGroup.LayoutParams(PickerViews.MATCH, ThemeUi.dp(context, HEIGHT)))
        box.addView(card)
    }

    /** [parts] next to each other, then the arrow at the end. A name takes the room that's left, cut off when it's longer. */
    private fun row(vararg parts: View): LinearLayout {
        val row = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            val side = ThemeUi.dp(context, 16)
            setPadding(side, 0, side, 0)
        }
        for (part in parts) row.addView(part, part.layoutParams ?: LinearLayout.LayoutParams(0, PickerViews.WRAP, 1f))
        // The server tag's texts keep their width, so something else has to push the arrow to the end.
        if (chip in parts) row.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        val arrow = ImageView(context)
        val icon = Utils.getResId("ic_arrow_right_24dp", "drawable")
        if (icon != 0) arrow.setImageDrawable(ContextCompat.getDrawable(context, icon)?.mutate())
        arrow.setColorFilter(ThemeUi.color(context, "colorInteractiveNormal", Color.LTGRAY))
        row.addView(arrow, LinearLayout.LayoutParams(ThemeUi.dp(context, 24), ThemeUi.dp(context, 24)))
        return row
    }

    /** The Nitro mark Discord puts after such headers. */
    private fun addNitroWheel(header: TextView) {
        val icon = Utils.getResId("ic_nitro_wheel_16dp", "drawable")
        if (icon == 0) return
        val wheel = ContextCompat.getDrawable(context, icon)?.mutate() ?: return
        wheel.setTint(ThemeUi.color(context, "colorTextNormal", Color.LTGRAY))
        header.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, wheel, null)
        header.compoundDrawablePadding = ThemeUi.dp(context, 4)
    }

    companion object {
        private const val TAG = "FixesProfilePickers"
        private const val SHEET = "FixesProfilePicker"

        /** Each card's height, in dp. */
        private const val HEIGHT = 64

        /** Adds the rows to the page, or returns null when it has them already. */
        fun addTo(screen: WidgetEditUserOrGuildMemberProfile): ProfileRows? {
            val list = screen.view?.findViewById<LinearLayout>(Utils.getResId("profile_container", "id")) ?: return null
            if (list.findViewWithTag<View>(TAG) != null) return null
            return ProfileRows(screen, list)
        }
    }
}
