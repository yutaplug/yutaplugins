package com.github.yutaplug.fixes.markdown

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.aliucord.Utils
import com.aliucord.api.SettingsAPI
import com.aliucord.fragments.ConfirmDialog
import com.aliucord.fragments.SettingsPage
import com.discord.utilities.colors.ColorPickerUtils
import com.github.yutaplug.fixes.ThemeUi
import com.lytefast.flexinput.R
import java.util.Locale
import b.k.a.a.f as ColorPicked

/** The Markdown fix's appearance options: heading and subtext sizes, heading and bullet colors. */
internal class MarkdownPage(private val settings: SettingsAPI, private val markdown: ModernMarkdown) : SettingsPage() {
    /** Shows each row's current value; run again after every change. */
    private val values = ArrayList<() -> Unit>()

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        setActionBarTitle("Markdown appearance")
        setActionBarSubtitle("Fixes")
        values.clear()
        val ctx = requireContext()
        linearLayout.setPadding(0, 0, 0, ThemeUi.dp(ctx, 16))
        linearLayout.setBackgroundColor(ThemeUi.color(ctx, "colorBackgroundPrimary", Color.DKGRAY))

        section("Headings") {
            var index = 0
            while (index < MarkdownLook.headingColors.size) {
                sizeRow(MarkdownLook.sizes[index])
                colorRow(MarkdownLook.headingColors[index])
                index++
            }
            sizeRow(MarkdownLook.subtext)
        }
        line()
        section("Lists") {
            colorRow(MarkdownLook.bullets)
            row("Reset appearance") { askReset() }
            subtext("Changes show in messages on screen right away.")
        }
        line()
        section("What this fixes") {
            for ((title, text) in FEATURES) feature(title, text)
        }
    }

    /** Where rows go: the page, or a section's card with Fixes settings on cards. */
    private lateinit var place: LinearLayout

    private fun section(title: String, fill: () -> Unit) {
        sectionTitle(title)
        markdown.plugin.settingsCards.card(linearLayout) {
            place = it
            fill()
        }
    }

    override fun onDestroyView() {
        values.clear()
        super.onDestroyView()
    }

    private fun track(show: () -> Unit) {
        values.add(show)
        show()
    }

    private fun applyChange() {
        for (show in values) show()
        markdown.refresh()
    }

    // region rows

    /**
     * A size as a slider: Discord's own slider row from its Voice settings, from 0.10× to 3.00× in steps of 0.05.
     * Messages on screen follow when the slider is let go.
     */
    private fun sizeRow(size: SizeOption) {
        val ctx = requireContext()
        val voice = LayoutInflater.from(ctx).inflate(Utils.getResId("widget_settings_voice", "layout"), linearLayout, false)
        val wrap = voice.findViewById<ViewGroup>(Utils.getResId("settings_voice_output_volume_wrap", "id")) ?: return
        (wrap.parent as ViewGroup).removeView(wrap)
        val title = wrap.getChildAt(0) as? TextView
        val bar = wrap.findViewById<SeekBar>(Utils.getResId("settings_voice_output_volume", "id")) ?: return
        val lowest = Math.round(MarkdownLook.MIN_SIZE * 100 / STEP)
        val highest = Math.round(MarkdownLook.MAX_SIZE * 100 / STEP)
        bar.max = highest - lowest
        fun sizeAt(progress: Int) = (progress + lowest) * STEP / 100f
        fun label(scale: Float) {
            title?.text = size.label + ": " + times(scale) + if (Math.abs(scale - size.standard) < 0.001f) " (default)" else ""
        }
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                label(sizeAt(progress))
                if (fromUser) settings.setString(size.key, sizeAt(progress).toString())
            }

            override fun onStartTrackingTouch(seekBar: SeekBar) {}

            override fun onStopTrackingTouch(seekBar: SeekBar) = applyChange()
        })
        place.addView(wrap, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        track {
            val scale = size.read(settings)
            bar.progress = Math.round(scale * 100 / STEP) - lowest
            label(scale)
        }
    }

    private fun colorRow(option: ColorOption) {
        val value = row(option.label) { pickColor(option) }
        track {
            val custom = option.custom(settings)
            value.text = if (custom == null) "Theme" else option.hex(settings)
            val dot = custom?.let { swatch(it) }
            val chevron = value.compoundDrawablesRelative[2]
            value.setCompoundDrawablesRelativeWithIntrinsicBounds(dot, null, chevron, null)
            value.compoundDrawablePadding = ThemeUi.dp(requireContext(), 8)
        }
    }

    /**
     * A row from Discord's own Account settings (a label, and its value with an arrow on the right), with [title] as
     * its label. Returns its value view.
     */
    private fun row(title: String, onClick: () -> Unit): TextView {
        val account = LayoutInflater.from(requireContext())
            .inflate(Utils.getResId("widget_settings_account", "layout"), linearLayout, false)
        val row = account.findViewById<ViewGroup>(Utils.getResId("settings_account_tag_container", "id"))
        (row.parent as ViewGroup).removeView(row)
        row.findViewById<TextView>(Utils.getResId("settings_account_tag_label", "id")).text = title
        val value = row.findViewById<TextView>(Utils.getResId("settings_account_tag_text", "id"))
        value.text = ""
        row.setOnClickListener { onClick() }
        place.addView(row)
        return value
    }

    private fun sectionTitle(title: String) {
        linearLayout.addView(
            TextView(requireContext(), null, 0, R.i.UiKit_Settings_Item_Header).apply { text = title },
            LinearLayout.LayoutParams(-1, -2),
        )
    }

    private fun subtext(text: CharSequence) {
        place.addView(
            TextView(requireContext(), null, 0, R.i.UiKit_Settings_Item_SubText).apply { this.text = text },
            LinearLayout.LayoutParams(-1, -2),
        )
    }

    /** A feature's name in the header color, then what it does. */
    private fun feature(title: String, text: String) {
        val ctx = requireContext()
        val line = SpannableStringBuilder(title)
        line.setSpan(StyleSpan(Typeface.BOLD), 0, line.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        line.setSpan(ForegroundColorSpan(ThemeUi.color(ctx, "colorHeaderPrimary", Color.WHITE)), 0, line.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        line.append('\n').append(text)
        subtext(line)
    }

    private fun line() {
        if (markdown.plugin.settingsCards.started) return
        linearLayout.addView(View(requireContext(), null, 0, R.i.UiKit_Settings_Divider), LinearLayout.LayoutParams(-1, ThemeUi.dp(requireContext(), 1)))
    }

    private fun swatch(color: Int) = GradientDrawable().apply {
        val ctx = requireContext()
        shape = GradientDrawable.OVAL
        setColor(color)
        setStroke(ThemeUi.dp(ctx, 1), ThemeUi.color(ctx, "colorTextMuted", Color.LTGRAY))
        setSize(ThemeUi.dp(ctx, 14), ThemeUi.dp(ctx, 14))
    }

    // endregion

    // region dialogs


    /**
     * Discord's own color picker (as for role and folder colors): its colors, or any other in Custom. Reset goes back
     * to the theme's color.
     */
    private fun pickColor(option: ColorOption) {
        val ctx = requireContext()
        val shown = option.custom(settings) ?: MarkdownLook.parseHex(option.hex(settings)) ?: Color.WHITE
        val title = Utils.getResId("cpv_default_title", "string")
        val picker = ColorPickerUtils.INSTANCE.buildColorPickerDialog(ctx, title, shown or 0xFF000000.toInt())
        picker.k = object : ColorPicked {
            override fun onColorSelected(dialogId: Int, color: Int) {
                saveColor(option, String.format(Locale.ROOT, "#%06X", color and 0xFFFFFF))
            }

            override fun onColorReset(dialogId: Int) = saveColor(option, null)

            override fun onDialogDismissed(dialogId: Int) {}
        }
        picker.show(parentFragmentManager, "MarkdownColor")
    }

    /** No [hex]: back to the theme color, keeping the last custom one for next time. */
    private fun saveColor(option: ColorOption, hex: String?) {
        if (hex != null) settings.setString(option.hexKey, hex)
        settings.setBool(option.switchKey, hex != null)
        applyChange()
    }

    private fun askReset() {
        val dialog = ConfirmDialog()
        dialog.setTitle("Reset appearance?")
            .setDescription("Text sizes go back to their defaults, and headings and bullets to the theme's colors.")
            .setIsDangerous(true)
            .setOnOkListener {
                for (size in MarkdownLook.sizes) settings.setString(size.key, size.standard.toString())
                for (option in MarkdownLook.headingColors + MarkdownLook.bullets) {
                    settings.setString(option.hexKey, option.standard)
                    settings.setBool(option.switchKey, false)
                }
                applyChange()
                dialog.dismiss()
            }
        dialog.show(parentFragmentManager, "MarkdownReset")
    }

    // endregion

    private fun number(value: Float) = String.format(Locale.US, "%.2f", value)

    private fun times(value: Float) = number(value) + "×"

    private companion object {
        /** The size slider's step, in hundredths. */
        const val STEP = 5

        val FEATURES = listOf(
            "Headings   #   ##   ###" to
                "A line starting with #, ## or ### and a space is a big, bold title. Their sizes and colors can be " +
                "changed above.",
            "Subtext   -#" to "A line starting with -# and a space is small, grey text.",
            "Lists   -   *   1." to
                "Lines starting with - or * get bullets, and 1. numbers. Two more spaces before one put it in a " +
                "list inside the one above. A - right after a numbered line keeps counting, as in current Discord.",
            "Block quotes   >   >>>" to
                "Drawn like Discord's own, so that lists, headings and code blocks in a quote line up next to its bar.",
            "Code blocks   ```" to
                "The box no longer goes missing after an edit or at the end of a message, also shows for " +
                "```code``` on one line, and fits in quotes and lists. ```ansi and ```diff blocks get their colors.",
            "Masked links   [text](https://…)" to "The text is a link in every message.",
            "Game mentions   <@\$id>" to "Show the game's icon and name. Tap one to see the game's profile.",
            "Command mentions   </name:id>" to "Show the command. Tap one to put it in the message box.",
            "Hex colors   #5865F2" to "Shown in their own color.",
            "Timestamps   <t:…:s>   <t:…:S>" to "Show the short date with the time, which 126.21 didn't know.",
            "Replies" to "A reply's preview shows a heading's text at normal size, without its #.",
            "Forum posts" to
                "**bold** at the start of a line no longer turns into a bullet, and posts get quotes, masked links " +
                "and the rest of the Markdown messages have.",
        )
    }
}
