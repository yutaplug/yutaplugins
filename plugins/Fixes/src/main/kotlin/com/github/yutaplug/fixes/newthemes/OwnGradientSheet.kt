package com.github.yutaplug.fixes.newthemes

import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.fragment.app.DialogFragment
import com.aliucord.Utils
import com.aliucord.widgets.BottomSheet
import com.discord.utilities.colors.ColorPickerUtils
import com.discord.views.CheckedSetting
import com.github.yutaplug.fixes.FixOptionsPage
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.voice.SheetRows
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.lytefast.flexinput.R
import b.k.a.a.f as ColorPicked

/**
 * Makes or changes the user's own gradient ([OwnGradient]), over the Appearance page: a preview, its colors (picked with
 * Discord's own color picker), its direction and intensity, and whether it's light. Nothing changes until it's saved.
 */
internal class OwnGradientSheet : BottomSheet() {
    private var draft = OwnGradient.FIRST
    private var preview: View? = null
    private var previewTexts: List<TextView> = emptyList()
    private var colorList: LinearLayout? = null
    private var angleRow: View? = null

    override fun onViewCreated(view: View, bundle: Bundle?) {
        super.onViewCreated(view, bundle)
        val fix = NewThemesFix.active
        if (fix == null) {
            dismissAllowingStateLoss()
            return
        }
        // Also what was picked so far, when Android made the sheet again (after turning the phone).
        draft = bundle?.getString(DRAFT)?.let { OwnGradient.parse(it) } ?: fix.own() ?: OwnGradient.FIRST
        // A color picker it made again has lost its listener, and would crash on a pick.
        (parentFragmentManager.findFragmentByTag(PICKER) as? DialogFragment)?.dismissAllowingStateLoss()
        setBottomSheetCollapsedStateDisabled()
        setBottomSheetState(BottomSheetBehavior.STATE_EXPANDED)
        val context = requireContext()

        addView(SheetRows.header(context, "Custom gradient"))
        addView(makePreview())
        addView(
            FixOptionsPage.makeSubtext(
                context,
                "Colors that text would be hard to read on are shown a bit darker, or lighter in a light theme.",
            ),
        )

        addView(SheetRows.header(context, "Colors"))
        colorList = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }.also { addView(it) }

        angleRow = slider("Direction", 359 / ANGLE_STEP, draft.angle / ANGLE_STEP, { "${it * ANGLE_STEP}°" }) {
            draft = draft.with(angle = it * ANGLE_STEP)
        }
        slider("Color intensity", 100, draft.intensity, { "$it%" }) { draft = draft.with(intensity = it) }

        val light = Utils.createCheckedSetting(
            context,
            CheckedSetting.ViewType.SWITCH,
            "Light theme",
            "Dark text on light colors, instead of light text on dark ones.",
        )
        light.isChecked = !draft.dark
        light.setOnCheckedListener { on ->
            draft = draft.with(dark = !on)
            drawPreview()
        }
        addView(light)

        addView(
            SheetRows.button(context, "Save") {
                val saved = draft
                val screen = requireActivity()
                // Gone before the theme changes: that makes the screen again, which would bring the sheet back.
                dismissAllowingStateLoss()
                Utils.mainThread.post { NewThemesFix.active?.useOwn(saved, screen) }
            },
        )
        drawColors()
        drawPreview()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(DRAFT, draft.value)
    }

    override fun onDestroyView() {
        preview = null
        previewTexts = emptyList()
        colorList = null
        angleRow = null
        super.onDestroyView()
    }

    // region preview

    /** A piece of a chat over the gradient, as it will look. */
    private fun makePreview(): View {
        val context = requireContext()
        val pad = ThemeUi.dp(context, 16)
        val name = TextView(context, null, 0, R.i.UiKit_TextView_Semibold).apply { text = "Preview" }
        val message = TextView(context, null, 0, R.i.UiKit_TextView).apply { text = "This is how messages will look." }
        val muted = TextView(context, null, 0, R.i.UiKit_TextView_Subtext).apply { text = "And smaller text, like times." }
        previewTexts = listOf(name, message, muted)
        val radius = ThemeUi.dp(context, 8).toFloat()
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 2, pad, pad * 2)
            for (text in previewTexts) addView(text)
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, radius)
            }
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(pad, 0, pad, pad / 2) }
            preview = this
        }
    }

    private fun drawPreview() {
        val theme = draft.theme
        val look = Look(if (draft.dark) BaseTheme.ASH else BaseTheme.LIGHT, theme)
        preview?.background = NitroBackdrop(theme, look.backdropLayer())
        // 126.21's own header, normal and muted text colors in its dark and light themes.
        val colors = if (draft.dark) DARK_TEXTS else LIGHT_TEXTS
        for ((i, text) in previewTexts.withIndex()) text.setTextColor(OPAQUE or colors[i])
    }

    // endregion

    // region colors

    private fun drawColors() {
        val list = colorList ?: return
        val context = list.context
        list.removeAllViews()
        for ((i, color) in draft.colors.withIndex()) {
            val (row, value) = FixOptionsPage.makeValueRow(context, "Color ${i + 1}") { pickColor(i) }
            value.text = "#" + OwnGradient.hex(color)
            value.setCompoundDrawablesRelativeWithIntrinsicBounds(dot(color), null, value.compoundDrawablesRelative[2], null)
            value.compoundDrawablePadding = ThemeUi.dp(context, 8)
            list.addView(row, LinearLayout.LayoutParams(-1, -2))
        }
        if (draft.colors.size < OwnGradient.MAX_COLORS) {
            val (row, value) = FixOptionsPage.makeValueRow(context, "Add a color") {
                changeColors(draft.colors + nextColor(draft.colors[draft.colors.size - 1]))
                pickColor(draft.colors.size - 1)
            }
            value.text = "${draft.colors.size} of ${OwnGradient.MAX_COLORS}"
            list.addView(row, LinearLayout.LayoutParams(-1, -2))
        }
        // One color has no direction.
        angleRow?.visibility = if (draft.colors.size > 1) View.VISIBLE else View.GONE
    }

    private fun changeColors(colors: List<Int>) {
        draft = draft.with(colors = colors)
        drawColors()
        drawPreview()
    }

    /** A new color to start from: the last one, further around the color wheel. */
    private fun nextColor(last: Int): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(OPAQUE or last, hsv)
        hsv[0] = (hsv[0] + 45f) % 360f
        return Color.HSVToColor(hsv) and 0xFFFFFF
    }

    /** Discord's own color picker, as for role colors. Its Reset button takes the color out instead, unless it's the only one. */
    private fun pickColor(index: Int) {
        val context = requireContext()
        val picker = ColorPickerUtils.INSTANCE.buildColorPickerDialog(
            context,
            Utils.getResId("cpv_default_title", "string"),
            OPAQUE or draft.colors[index],
        )
        // Not through Utils.getResId: Discord has an id called "remove" too.
        val remove = context.resources.getIdentifier("remove", "string", "com.discord")
        picker.requireArguments().apply {
            putBoolean("allowReset", draft.colors.size > 1 && remove != 0)
            if (remove != 0) putInt("resetButtonText", remove)
        }
        picker.k = object : ColorPicked {
            override fun onColorSelected(dialogId: Int, color: Int) {
                val colors = ArrayList(draft.colors)
                if (index < colors.size) colors[index] = color and 0xFFFFFF
                changeColors(colors)
            }

            override fun onColorReset(dialogId: Int) {
                val colors = ArrayList(draft.colors)
                if (colors.size > 1 && index < colors.size) colors.removeAt(index)
                changeColors(colors)
            }

            override fun onDialogDismissed(dialogId: Int) {}
        }
        picker.show(parentFragmentManager, PICKER)
    }

    private fun dot(color: Int) = GradientDrawable().apply {
        val context = requireContext()
        val size = ThemeUi.dp(context, 20)
        shape = GradientDrawable.OVAL
        setColor(OPAQUE or color)
        setStroke(ThemeUi.dp(context, 1), ThemeUi.color(context, "colorTextMuted", Color.LTGRAY))
        setSize(size, size)
    }

    // endregion

    /** Discord's own volume slider from Voice settings, with [title] and its value above it. Returns its row, already added. */
    private fun slider(title: String, max: Int, start: Int, shown: (Int) -> String, changed: (Int) -> Unit): View? {
        val page = LayoutInflater.from(requireContext()).inflate(Utils.getResId("widget_settings_voice", "layout"), linearLayout, false)
        val row = page.findViewById<ViewGroup>(Utils.getResId("settings_voice_output_volume_wrap", "id")) ?: return null
        val bar = row.findViewById<SeekBar>(Utils.getResId("settings_voice_output_volume", "id")) ?: return null
        (row.parent as ViewGroup).removeView(row)
        // Two of these are in one sheet: with the same id, Android would give both the same place when it restores them.
        bar.id = View.generateViewId()
        row.background = null
        val label = row.getChildAt(0) as? TextView
        bar.max = max
        bar.progress = start
        label?.text = "$title: ${shown(start)}"
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                label?.text = "$title: ${shown(progress)}"
                if (!fromUser) return
                changed(progress)
                drawPreview()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar) {}

            override fun onStopTrackingTouch(seekBar: SeekBar) {}
        })
        addView(row)
        return row
    }

    companion object {
        const val TAG = "FixesOwnGradient"
        private const val PICKER = "FixesOwnGradientColor"
        private const val DRAFT = "gradient"

        /** The direction slider's step, in degrees. */
        private const val ANGLE_STEP = 5

        private val DARK_TEXTS = intArrayOf(0xFFFFFF, 0xDCDDDE, 0xA3A6AA)
        private val LIGHT_TEXTS = intArrayOf(0x060607, 0x2E3338, 0x5E6772)
    }
}
