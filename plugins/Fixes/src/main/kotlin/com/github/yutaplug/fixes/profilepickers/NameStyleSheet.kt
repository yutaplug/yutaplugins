package com.github.yutaplug.fixes.profilepickers

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.DialogFragment
import com.aliucord.Utils
import com.discord.stores.StoreStream
import com.discord.utilities.colors.ColorPickerUtils
import com.github.yutaplug.fixes.FixOptionsPage
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.profilestyles.NameLook
import com.github.yutaplug.fixes.profilestyles.NamePainter
import com.lytefast.flexinput.R
import org.json.JSONArray
import org.json.JSONObject
import b.k.a.a.f as ColorPicked

/**
 * Picks your display name's font, effect and colors, shown on your name at the top. The choices are the ones Discord's
 * web app offers, and colors of your own can be mixed with Discord's color picker. Only opened with Nitro ([StyleNitro]).
 */
internal class NameStyleSheet : PickerSheet() {
    private var draft = PLAIN
    private var saved = PLAIN
    private var preview: TextView? = null
    private val fonts = ArrayList<Pair<Int, PickerViews.Tile>>()
    private val effects = ArrayList<Pair<Int, PickerViews.Tile>>()
    private val swatches = ArrayList<Pair<List<Int>, PickerViews.Tile>>()
    private var colors: LinearLayout? = null

    override fun onDestroyView() {
        preview = null
        colors = null
        fonts.clear()
        effects.clear()
        swatches.clear()
        super.onDestroyView()
    }

    override fun build(fix: ProfilePickersFix, worn: Worn) {
        // A color picker Android made again has lost its listener, and would crash on a pick.
        (parentFragmentManager.findFragmentByTag(PICKER) as? DialogFragment)?.dismissAllowingStateLoss()
        val context = requireContext()
        saved = worn.style ?: PLAIN
        draft = saved
        addTitle("Change Display Name Style", centered = true)
        preview = PickerViews.line(context, StoreStream.getUsers().me?.let { PickerViews.displayName(it) } ?: "").apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
            val side = ThemeUi.dp(context, 16)
            // Room for the glow and shadow of some effects.
            setPadding(side, side, side, side)
            layoutParams = asWideAsText()
            this@NameStyleSheet.addView(this)
        }

        addView(PickerViews.header(context, "Font"))
        for ((id, label) in FONTS) fonts.add(Pair(id, sample(context, label, NameStyle(id, NameLook.SOLID, emptyList()).look())))
        for ((id, tile) in fonts) {
            tile.setOnClickListener { change(draft.copy(font = id)) }
        }
        addView(PickerViews.grid(context, fonts.map { it.second }, 3, 72))

        addView(PickerViews.header(context, "Effect"))
        for ((id, label) in EFFECTS) effects.add(Pair(id, sample(context, label, NameStyle(DEFAULT_FONT, id, firstColors(id)).look())))
        for ((id, tile) in effects) {
            tile.setOnClickListener { if (draft.effect != id) change(NameStyle(draft.font, id, firstColors(id))) }
        }
        addView(PickerViews.grid(context, effects.map { it.second }, 3, 72))

        colors = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }.also { addView(it) }
        addApply(requireView()) { save(body(draft)) }
        drawColors()
        show()
    }

    override fun onSaveFailed() = show()

    /**
     * In the middle, and no wider than the text: a gradient starts where the view does, so text centered in a wider one
     * was past most of it, and only had its last color.
     */
    private fun asWideAsText() = LinearLayout.LayoutParams(PickerViews.WRAP, PickerViews.WRAP).apply { gravity = Gravity.CENTER_HORIZONTAL }

    /** A tile with a word in a style, and what it's called. */
    private fun sample(context: Context, label: String, look: NameLook?): PickerViews.Tile {
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        val word = PickerViews.line(context, "Sample").apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            // Room for Neon's glow.
            val side = ThemeUi.dp(context, 6)
            setPadding(side, 0, side, 0)
        }
        NamePainter.paint(word, look)
        column.addView(word, asWideAsText())
        val name = TextView(context, null, 0, R.i.UiKit_TextView_Subtext_SingleLine).apply {
            text = label
            gravity = Gravity.CENTER
        }
        column.addView(name, LinearLayout.LayoutParams(PickerViews.MATCH, PickerViews.WRAP))
        return PickerViews.Tile(context, column, PickerViews.Tile.filled())
    }

    private fun change(style: NameStyle) {
        val before = draft
        draft = style
        if (style.effect != before.effect || style.colors != before.colors) drawColors()
        show()
    }

    private fun show() {
        val now = draft
        preview?.let { NamePainter.paint(it, now.look()) }
        for ((id, tile) in fonts) tile.picked = id == now.font
        for ((id, tile) in effects) tile.picked = id == now.effect
        for ((list, tile) in swatches) tile.picked = list == now.colors
        canApply(now != saved)
    }

    // region colors

    /** The effect's presets, then each of its colors, to change it. */
    private fun drawColors() {
        val list = colors ?: return
        val context = list.context
        list.removeAllViews()
        swatches.clear()
        val now = draft
        list.addView(PickerViews.header(context, "Colors"))
        if (now.effect == NameLook.SOLID) swatches.add(Pair(emptyList(), swatch(context, listOf(textColor(context)))))
        for (preset in presets(now.effect)) swatches.add(Pair(preset, swatch(context, preset)))
        for ((preset, tile) in swatches) tile.setOnClickListener { change(draft.copy(colors = preset)) }
        list.addView(PickerViews.grid(context, swatches.map { it.second }, 6, 44))

        val shown = if (now.colors.isEmpty()) listOf(textColor(context)) else now.colors
        for ((i, color) in shown.withIndex()) {
            val (row, value) = FixOptionsPage.makeValueRow(context, if (shown.size == 1) "Color" else "Color ${i + 1}") { pickColor(i) }
            value.text = if (now.colors.isEmpty()) "Default" else String.format("#%06X", color)
            val dot = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(OPAQUE or color)
                setSize(ThemeUi.dp(context, 20), ThemeUi.dp(context, 20))
            }
            value.setCompoundDrawablesRelativeWithIntrinsicBounds(dot, null, value.compoundDrawablesRelative[2], null)
            value.compoundDrawablePadding = ThemeUi.dp(context, 8)
            list.addView(row, LinearLayout.LayoutParams(PickerViews.MATCH, PickerViews.WRAP))
        }
    }

    private fun swatch(context: Context, colors: List<Int>): PickerViews.Tile {
        val fill = View(context)
        fill.background = if (colors.size == 1) {
            GradientDrawable().apply { setColor(OPAQUE or colors[0]) }
        } else {
            GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, IntArray(colors.size) { OPAQUE or colors[it] })
        }
        (fill.background as GradientDrawable).cornerRadius = ThemeUi.dp(context, 5).toFloat()
        // Smaller than the tile, so the outline of the picked one is seen on any color.
        val edge = ThemeUi.dp(context, 4)
        return PickerViews.Tile(
            context,
            fill,
            FrameLayout.LayoutParams(PickerViews.MATCH, PickerViews.MATCH).apply { setMargins(edge, edge, edge, edge) },
        )
    }

    private fun pickColor(index: Int) {
        val context = requireContext()
        val now = draft
        val start = if (index < now.colors.size) now.colors[index] else textColor(context)
        val picker = ColorPickerUtils.INSTANCE.buildColorPickerDialog(context, Utils.getResId("cpv_default_title", "string"), OPAQUE or start)
        picker.requireArguments().putBoolean("allowReset", false)
        picker.k = object : ColorPicked {
            override fun onColorSelected(dialogId: Int, color: Int) {
                val style = draft
                val list = ArrayList(style.colors)
                if (index < list.size) list[index] = color and 0xFFFFFF else list.add(color and 0xFFFFFF)
                change(style.copy(colors = list))
            }

            override fun onColorReset(dialogId: Int) {}

            override fun onDialogDismissed(dialogId: Int) {}
        }
        picker.show(parentFragmentManager, PICKER)
    }

    private fun textColor(context: Context) = PickerViews.strong(context) and 0xFFFFFF

    // endregion

    private companion object {
        const val PICKER = "FixesNameStyleColor"
        const val OPAQUE = -0x1000000
        const val DEFAULT_FONT = 11

        /** Looks like no style, and is saved as none. Newer Discord has no "None" either. */
        val PLAIN = NameStyle(DEFAULT_FONT, NameLook.SOLID, emptyList())

        /** Discord's fonts and their names, in its order. */
        val FONTS = listOf(
            Pair(DEFAULT_FONT, "gg sans"),
            Pair(12, "Tempo"),
            Pair(3, "Sakura"),
            Pair(4, "Jellybean"),
            Pair(6, "Modern"),
            Pair(7, "Medieval"),
            Pair(8, "8Bit"),
            Pair(10, "Vampyre"),
            Pair(13, "Monkey Bars"),
            Pair(14, "Mainframe"),
            Pair(15, "Headbang"),
            Pair(16, "Journal"),
        )

        val EFFECTS = listOf(
            Pair(NameLook.SOLID, "Solid"),
            Pair(NameLook.GRADIENT, "Gradient"),
            Pair(NameLook.NEON, "Neon"),
            Pair(NameLook.TOON, "Toon"),
            Pair(NameLook.POP, "Pop"),
            Pair(NameLook.GUMMY, "Gummy"),
            Pair(NameLook.PRISM, "Prism"),
        )

        val ONE_COLOR = listOf(0x24E36D, 0x1C98EB, 0xC32AFF, 0xDA0149, 0xF93722, 0xC6A615).map { listOf(it) }
        val GRADIENTS = listOf(
            listOf(0x2AAEA6, 0xFFC490),
            listOf(0xE45EFF, 0x267DE0),
            listOf(0x7E4FCB, 0x67CB98),
            listOf(0xEFB4AA, 0xE46CE2),
            listOf(0xF5983C, 0xE55AE7),
        )
        val GUMMIES = listOf(
            listOf(0xE9A9D5, 0xA9DDF0, 0xB9A7EE, 0xB9EACB),
            listOf(0xFF6FC2, 0xF54FA8, 0xFF9BD6, 0xD96AB7),
            listOf(0xFFB57A, 0xFF936F, 0xFF7C78, 0xF06B8A),
            listOf(0xC4ED65, 0x98DE60, 0x6CCD63, 0x45BC66),
            listOf(0x7CB8FF, 0x8EE0D0, 0x9D94F5, 0x66CFF0),
            listOf(0xD77BFF, 0xB56BFF, 0xE45CE5, 0x8B6CFF),
            listOf(0xD83A5F, 0xC94BCB, 0x8B5CFF, 0xB06CFF),
        )
        val PRISMS = listOf(
            listOf(0xFE9242, 0x35ED7E, 0xFFE047, 0xFF4CD2, 0x5865F2),
            listOf(0x7EE7D8, 0x7CCBFF, 0x7F8CFF, 0xB56DFF, 0xF38AD8),
            listOf(0x7A0906, 0xC81E12, 0xF45A18, 0xFF9500, 0xFFD447),
        )

        fun presets(effect: Int): List<List<Int>> = when (effect) {
            NameLook.GRADIENT, NameLook.GLOW -> GRADIENTS
            NameLook.GUMMY -> GUMMIES
            NameLook.PRISM -> PRISMS
            else -> ONE_COLOR
        }

        /** The colors an effect starts with. A solid name starts in the theme's text color, which is saved as none. */
        fun firstColors(effect: Int): List<Int> = if (effect == NameLook.SOLID) emptyList() else presets(effect)[0]

        fun body(style: NameStyle): JSONObject {
            val worn = style.takeIf { it != PLAIN }
            return JSONObject()
                .put("display_name_font_id", worn?.font ?: JSONObject.NULL)
                .put("display_name_effect_id", worn?.effect ?: JSONObject.NULL)
                .put("display_name_colors", worn?.let { JSONArray(it.colors) } ?: JSONObject.NULL)
        }
    }
}
