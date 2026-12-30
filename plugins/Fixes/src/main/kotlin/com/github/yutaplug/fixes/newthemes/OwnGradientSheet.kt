package com.github.yutaplug.fixes.newthemes

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.DialogFragment
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.widgets.BottomSheet
import com.discord.utilities.colors.ColorPickerUtils
import com.discord.utilities.drawable.DrawableCompat
import com.discord.views.CheckedSetting
import com.github.yutaplug.fixes.FixOptionsPage
import com.github.yutaplug.fixes.SheetFooter
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.updater.UpdaterUi
import com.github.yutaplug.fixes.voice.SheetRows
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.lytefast.flexinput.R
import b.k.a.a.f as ColorPicked

/**
 * Makes or changes the user's own gradient ([OwnGradient]), over the Appearance page: a preview, its colors (picked with
 * Discord's own color picker, and dragged into order), its direction and intensity, and whether it's light. Nothing
 * changes until it's saved, so only its back button and Android's close it: a swipe or a tap next to it, easily made by
 * accident, would lose what was picked.
 */
internal class OwnGradientSheet : BottomSheet() {
    private var draft = OwnGradient.FIRST
    private var preview: View? = null
    private var previewTexts: List<TextView> = emptyList()
    private var addRow: View? = null
    private var addCount: TextView? = null
    private var angleRow: View? = null
    private val colorRows = ColorRows()
    private val drag = ItemTouchHelper(Dragging())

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
        (dialog as? BottomSheetDialog)?.apply {
            behavior.isDraggable = false
            setCanceledOnTouchOutside(false)
        }
        val context = requireContext()

        pinTopBar(view)
        addView(makePreview())
        addView(
            FixOptionsPage.makeSubtext(
                context,
                "Colors that text would be hard to read on are shown a bit darker, or lighter in a light theme.",
            ),
        )

        addView(SheetRows.header(context, "Colors"))
        val list = RecyclerView(context)
        list.layoutManager = LinearLayoutManager(context)
        list.adapter = colorRows
        // The sheet scrolls, not the list in it.
        list.isNestedScrollingEnabled = false
        list.overScrollMode = View.OVER_SCROLL_NEVER
        list.layoutParams = LinearLayout.LayoutParams(-1, -2)
        drag.attachToRecyclerView(list)
        addView(list)
        val (add, count) = FixOptionsPage.makeValueRow(context, "Add a color") {
            changeColors(draft.colors + nextColor(draft.colors[draft.colors.size - 1]))
            pickColor(draft.colors.size - 1)
        }
        addRow = add
        addCount = count
        addView(add)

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
        addRow = null
        addCount = null
        angleRow = null
        drag.attachToRecyclerView(null)
        super.onDestroyView()
    }

    /** The title with a back button before it, above what scrolls. */
    private fun pinTopBar(root: View) {
        val context = requireContext()
        val pad = ThemeUi.dp(context, 16)
        val back = ImageView(context).apply {
            setImageDrawable(
                UpdaterUi.drawable(context, "ic_arrow_back_white_24dp", ThemeUi.color(context, "colorInteractiveNormal", Color.LTGRAY)),
            )
            setPadding(pad, pad, pad, pad)
            val ripple = ThemeUi.resourceId("selectableItemBackgroundBorderless", "attr")
            setBackgroundResource(DrawableCompat.getThemedDrawableRes(context, ripple, 0))
            val label = ThemeUi.resourceId("back", "string")
            contentDescription = if (label == 0) "Back" else context.getString(label)
            setOnClickListener { dismissAllowingStateLoss() }
        }
        val bar = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(back, LinearLayout.LayoutParams(-2, -2))
            addView(UpdaterUi.title(context, "Custom gradient"), LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = pad })
        }
        // Once the sheet's view is in its dialog.
        root.post {
            if (getView() !== root) return@post
            val place = LinearLayout.LayoutParams(-1, -2)
            if (SheetFooter.attachHeader(root, bar, place) == null) linearLayout.addView(bar, 0, place)
        }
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
        colorRows.notifyDataSetChanged()
        addCount?.text = "${draft.colors.size} of ${OwnGradient.MAX_COLORS}"
        addRow?.visibility = if (draft.colors.size < OwnGradient.MAX_COLORS) View.VISIBLE else View.GONE
        // One color has no direction.
        angleRow?.visibility = if (draft.colors.size > 1) View.VISIBLE else View.GONE
    }

    /** A color's row: its place in the gradient, the color, and a handle to drag it with, or the arrow when it's the only one. */
    private class ColorHolder(row: ViewGroup, val value: TextView, val handle: View) : RecyclerView.ViewHolder(row) {
        val label: TextView = row.findViewById(Utils.getResId("settings_account_tag_label", "id"))
        val arrow = value.compoundDrawablesRelative[2]
        val valueEnd = value.paddingEnd
        val background = row.background

        fun number() {
            if (adapterPosition >= 0) label.text = "Color ${adapterPosition + 1}"
        }
    }

    private inner class ColorRows : RecyclerView.Adapter<ColorHolder>() {
        override fun getItemCount(): Int = draft.colors.size

        @SuppressLint("ClickableViewAccessibility")
        override fun onCreateViewHolder(parent: ViewGroup, type: Int): ColorHolder {
            val context = parent.context
            var made: ColorHolder? = null
            val (row, value) = FixOptionsPage.makeValueRow(context, "") {
                val at = made?.adapterPosition ?: -1
                if (at >= 0 && at < draft.colors.size) pickColor(at)
            }
            row.layoutParams = RecyclerView.LayoutParams(-1, -2)
            value.compoundDrawablePadding = ThemeUi.dp(context, 8)
            val handle = ImageView(context).apply {
                val icon = DrawableCompat.getThemedDrawableRes(context, ThemeUi.resourceId("ic_drag_handle", "attr"), 0)
                if (icon != 0) setImageDrawable(ContextCompat.getDrawable(context, icon))
                scaleType = ImageView.ScaleType.CENTER
                setPaddingRelative(ThemeUi.dp(context, 8), 0, ThemeUi.dp(context, 16), 0)
            }
            (row as ViewGroup).addView(handle, LinearLayout.LayoutParams(ThemeUi.dp(context, 48), -1))
            val holder = ColorHolder(row, value, handle)
            made = holder
            // Holding the row anywhere drags it too.
            handle.setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) drag.startDrag(holder)
                false
            }
            return holder
        }

        override fun onBindViewHolder(holder: ColorHolder, position: Int) {
            val color = draft.colors[position]
            val value = holder.value
            val alone = draft.colors.size == 1
            holder.number()
            value.text = "#" + OwnGradient.hex(color)
            value.setCompoundDrawablesRelativeWithIntrinsicBounds(dot(value.context, color), null, if (alone) holder.arrow else null, null)
            value.setPaddingRelative(value.paddingStart, value.paddingTop, if (alone) holder.valueEnd else 0, value.paddingBottom)
            holder.handle.visibility = if (alone) View.GONE else View.VISIBLE
        }
    }

    private inner class Dragging : ItemTouchHelper.Callback() {
        override fun getMovementFlags(list: RecyclerView, holder: RecyclerView.ViewHolder): Int =
            if (draft.colors.size > 1) makeMovementFlags(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0) else 0

        override fun onMove(list: RecyclerView, holder: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder): Boolean {
            val from = holder.adapterPosition
            val to = target.adapterPosition
            val colors = ArrayList(draft.colors)
            if (from < 0 || to < 0 || from >= colors.size || to >= colors.size) return false
            colors.add(to, colors.removeAt(from))
            draft = draft.with(colors = colors)
            colorRows.notifyItemMoved(from, to)
            // The numbers are the places, so they stay in order while the colors move.
            var i = 0
            while (i < list.childCount) (list.getChildViewHolder(list.getChildAt(i++)) as? ColorHolder)?.number()
            drawPreview()
            return true
        }

        override fun onSelectedChanged(holder: RecyclerView.ViewHolder?, state: Int) {
            super.onSelectedChanged(holder, state)
            if (state != ItemTouchHelper.ACTION_STATE_DRAG) return
            // The popups' color, solid also with a gradient theme, so the rows it's over don't show through.
            holder?.itemView?.apply { setBackgroundColor(ThemeUi.color(context, "colorBackgroundFloating", Color.DKGRAY)) }
        }

        /** The row was let go. */
        override fun clearView(list: RecyclerView, holder: RecyclerView.ViewHolder) {
            super.clearView(list, holder)
            holder.itemView.background = (holder as? ColorHolder)?.background
        }

        override fun onSwiped(holder: RecyclerView.ViewHolder, direction: Int) {}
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

    private fun dot(context: Context, color: Int) = GradientDrawable().apply {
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
