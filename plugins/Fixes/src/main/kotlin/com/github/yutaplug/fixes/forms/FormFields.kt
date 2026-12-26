package com.github.yutaplug.fixes.forms

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.InputFilter
import android.text.InputType
import android.text.format.Formatter
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.aliucord.Utils
import com.aliucord.views.Button
import com.discord.api.botuikit.ActionRowComponent
import com.discord.api.botuikit.Component
import com.discord.api.botuikit.TextComponent
import com.discord.utilities.color.ColorCompat
import com.discord.utilities.colors.ColorPickerUtils
import com.discord.utilities.view.text.SimpleDraweeSpanTextView
import com.discord.views.CheckedSetting
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.componentsv2.V2Component
import com.github.yutaplug.fixes.componentsv2.V2Views
import com.google.android.material.textfield.TextInputLayout
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import b.k.a.a.f as ColorPicked

/**
 * A form (a bot's modal) in the current format: fields wrapped in labels (type 18), and the field types newer than
 * 126.21 (selects, radio groups, checkboxes, files, colors, text). Builds the fields with 126.21's own views (its form text field,
 * its settings check and radio rows), checks the answers, and writes them in the shape Discord expects back.
 */
internal class FormFields(private val context: FragmentActivity, private val container: LinearLayout) {
    /** One field: its view, a problem with its answer if any, and its answer as sent. */
    private abstract class Field {
        abstract fun problem(): String?

        abstract fun answer(): JSONObject
    }

    /** What's sent for each top-level component, in order (labels around their field, or an old action row). */
    private val answers = ArrayList<() -> JSONObject>()
    private val fields = ArrayList<Field>()

    /** The files the last [answers] refer to, by their place here. */
    private val sentFiles = ArrayList<FormFile>()

    fun add(component: Component) {
        when (component) {
            is V2Component -> addNew(JSONObject(component.json))
            is ActionRowComponent -> {
                val input = component.b().firstOrNull() as? TextComponent ?: return
                val field = text(input.b() ?: "", null, input.a(), input.g()?.name == "PARAGRAPH", input.d(), input.c(), input.f() == true, input.e(), input.h())
                answers.add { JSONObject().put("type", ACTION_ROW).put("components", JSONArray().put(field.answer())) }
            }
        }
    }

    /** The first problem with the answers, to show before sending. */
    fun problem(): String? {
        for (field in fields) field.problem()?.let { return it }
        return null
    }

    /** The answers as sent; [files] then has the files they refer to. */
    fun answers(): JSONArray {
        sentFiles.clear()
        val out = JSONArray()
        for (answer in answers) out.put(answer())
        return out
    }

    fun files(): List<FormFile> = ArrayList(sentFiles)

    private fun addNew(json: JSONObject) {
        when (json.optInt("type")) {
            TEXT_DISPLAY -> container.addView(markdown(json.optString("content")))
            LABEL -> {
                val inner = json.optJSONObject("component") ?: return
                val label = json.optString("label")
                val description = json.optString("description").takeIf { it.isNotEmpty() && it != "null" }
                val field = field(label, description, inner) ?: return
                answers.add { JSONObject().put("type", LABEL).put("component", field.answer()) }
            }
        }
    }

    private fun field(label: String, description: String?, json: JSONObject): Field? {
        val customId = json.optString("custom_id")
        // Left out means optional for every kind of field, as in Discord's web client (`required ?? false`) and
        // 126.21's own forms. The docs' "defaults to true" is about what bots send.
        val required = json.optBoolean("required", false)
        return when (val type = json.optInt("type")) {
            TEXT_INPUT -> text(
                label,
                description,
                customId,
                json.optInt("style", 1) == 2,
                json.optInt("min_length", 0),
                json.optInt("max_length", 4000),
                required,
                json.optString("placeholder").takeIf { it.isNotEmpty() && it != "null" },
                json.optString("value").takeIf { it.isNotEmpty() && it != "null" },
            )
            STRING_SELECT, RADIO_GROUP, CHECKBOX_GROUP -> {
                val multi = type == CHECKBOX_GROUP || (type == STRING_SELECT && json.optInt("max_values", 1) > 1)
                val min = if (type == RADIO_GROUP) 1 else json.optInt("min_values", 1)
                val max = if (multi) json.optInt("max_values", 25) else 1
                // A select or checkbox group that allows zero picks can be left empty, whatever `required` says
                // (bots often mark optional selects only that way).
                val optional = !required || (type != RADIO_GROUP && json.has("min_values") && min <= 0)
                choices(label, description, type, customId, json.optJSONArray("options") ?: JSONArray(), multi, min, max, !optional)
            }
            CHECKBOX -> checkbox(label, description, customId, json.optBoolean("default", false))
            FILE_UPLOAD -> {
                val max = json.optInt("max_values", MAX_FILES)
                // A required field needs a file even when its minimum says none.
                val min = Math.max(json.optInt("min_values", 0), if (required) 1 else 0)
                upload(label, description, customId, min, max, required)
            }
            COLOR_PICKER -> color(label, description, customId, if (json.isNull("default")) null else json.optInt("default"), required)
            else -> unsupported(label, description, type, customId, required)
        }
    }

    // region field kinds

    private fun text(
        label: String,
        description: String?,
        customId: String,
        paragraph: Boolean,
        min: Int,
        max: Int,
        required: Boolean,
        placeholder: String?,
        value: String?,
    ): Field {
        // 126.21's own form field: a section header label, and a text box.
        val root = LayoutInflater.from(context).inflate(Utils.getResId("bot_uikit_text_input", "layout"), container, false)
        root.findViewById<TextView>(Utils.getResId("label", "id"))?.text = label
        val layout = root.findViewById<TextInputLayout>(Utils.getResId("layout", "id"))
        val edit = root.findViewById<EditText>(Utils.getResId("edit_text", "id"))
        placeholder?.let { layout?.hint = it }
        value?.let { edit?.setText(it) }
        if (max > 0) edit?.filters = arrayOf(InputFilter.LengthFilter(max))
        if (paragraph) {
            edit?.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            edit?.minLines = 3
        }
        container.addView(root)
        description?.let { container.addView(describe(it)) }
        val field = object : Field() {
            override fun problem(): String? {
                val text = edit?.text?.toString() ?: ""
                val message = when {
                    text.isEmpty() && required -> "$label: this field is required."
                    text.isNotEmpty() && (text.length < min || text.length > max) -> "$label: must be $min to $max characters."
                    else -> null
                }
                layout?.error = message
                return message
            }

            override fun answer() = JSONObject().put("type", TEXT_INPUT).put("custom_id", customId).put("value", edit?.text?.toString() ?: "")
        }
        fields.add(field)
        return field
    }

    /** Options as Discord's own settings rows: radio buttons for one answer, checkboxes for several. */
    private fun choices(
        label: String,
        description: String?,
        type: Int,
        customId: String,
        options: JSONArray,
        multi: Boolean,
        min: Int,
        max: Int,
        required: Boolean,
    ): Field {
        container.addView(header(label))
        description?.let { container.addView(describe(it)) }
        val rows = ArrayList<Pair<String, CheckedSetting>>()
        var i = 0
        while (i < options.length()) {
            val option = options.optJSONObject(i++) ?: continue
            val sub = option.optString("description").takeIf { it.isNotEmpty() && it != "null" }
            val emoji = option.optJSONObject("emoji")?.optString("name")?.takeIf { it.isNotEmpty() && it != "null" && option.optJSONObject("emoji")?.isNull("id") != false }
            val title = (if (emoji != null) "$emoji " else "") + option.optString("label")
            val row = Utils.createCheckedSetting(context, if (multi) CheckedSetting.ViewType.CHECK else CheckedSetting.ViewType.RADIO, title, sub)
            row.isChecked = option.optBoolean("default", false)
            rows.add(option.optString("value") to row)
            container.addView(row)
        }
        if (!multi) {
            // One answer: picking one clears the others.
            for ((_, row) in rows) {
                row.setOnCheckedListener { checked ->
                    if (checked) for ((_, other) in rows) if (other !== row && other.isChecked) other.isChecked = false
                }
            }
        }
        val field = object : Field() {
            fun picked() = rows.filter { it.second.isChecked }.map { it.first }

            override fun problem(): String? {
                val count = picked().size
                return when {
                    count == 0 && required -> "$label: pick ${if (multi) "at least $min" else "one"}."
                    count > 0 && multi && (count < min || count > max) -> "$label: pick $min to $max."
                    else -> null
                }
            }

            override fun answer(): JSONObject {
                val out = JSONObject().put("type", type).put("custom_id", customId)
                val picked = picked()
                // A radio group answers with one value, the others with a list.
                if (type == RADIO_GROUP) {
                    if (picked.isNotEmpty()) out.put("value", picked[0])
                } else {
                    out.put("values", JSONArray(picked))
                }
                return out
            }
        }
        fields.add(field)
        return field
    }

    private fun checkbox(label: String, description: String?, customId: String, checked: Boolean): Field {
        val row = Utils.createCheckedSetting(context, CheckedSetting.ViewType.CHECK, label, description)
        row.isChecked = checked
        container.addView(row)
        val field = object : Field() {
            override fun problem(): String? = null

            override fun answer() = JSONObject().put("type", CHECKBOX).put("custom_id", customId).put("value", row.isChecked)
        }
        fields.add(field)
        return field
    }

    /** Files: a button that opens the phone's picker, and a row for each picked file with an X to take it out. */
    private fun upload(label: String, description: String?, customId: String, min: Int, max: Int, required: Boolean): Field {
        container.addView(header(label))
        description?.let { container.addView(describe(it)) }
        val files = ArrayList<FormFile>()
        val rows = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val button = Button(context)
        button.text = if (max == 1) "Choose a file" else "Choose files"
        fun refresh() {
            button.visibility = if (files.size < max) View.VISIBLE else View.GONE
        }

        fun addRow(file: FormFile) {
            files.add(file)
            val row = fileRow(file) { row ->
                files.remove(file)
                rows.removeView(row)
                refresh()
            }
            rows.addView(row)
            refresh()
        }

        button.setOnClickListener {
            FormFiles.pick(context, max - files.size > 1) { uris ->
                if (uris.size > max - files.size) Utils.showToast("$label takes up to $max files")
                val taken: List<Uri> = uris.take(max - files.size)
                Utils.threadPool.execute {
                    val limit = FormFiles.limitMb()
                    for (uri in taken) {
                        val file = try {
                            FormFiles.read(context, uri)
                        } catch (_: Throwable) {
                            Utils.showToast("That file can't be read")
                            continue
                        }
                        when {
                            file.size <= 0L -> Utils.showToast("${file.name} is empty")
                            file.size > limit * 1024L * 1024L -> Utils.showToast("${file.name} is over the $limit MB limit")
                            else -> Utils.mainThread.post { if (files.size < max) addRow(file) }
                        }
                    }
                }
            }
        }
        container.addView(rows)
        container.addView(
            button,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            },
        )
        val field = object : Field() {
            override fun problem(): String? = when {
                files.isEmpty() && required -> "$label: choose ${if (min > 1) "at least $min files" else "a file"}."
                files.isNotEmpty() && files.size < min -> "$label: choose at least $min files."
                else -> null
            }

            override fun answer(): JSONObject {
                val values = JSONArray()
                for (file in files) {
                    values.put(sentFiles.size.toString())
                    sentFiles.add(file)
                }
                return JSONObject().put("type", FILE_UPLOAD).put("custom_id", customId).put("values", values)
            }
        }
        fields.add(field)
        return field
    }

    /** A picked file, as Discord's own row for a file being uploaded: its name and size, with an X at the end. */
    private fun fileRow(file: FormFile, onRemove: (View) -> Unit): View {
        val row = LayoutInflater.from(context).inflate(Utils.getResId("view_chat_upload", "layout"), container, false)
        val tint = ThemeUi.color(context, "colorInteractiveNormal", Color.LTGRAY)
        row.findViewById<ImageView>(Utils.getResId("file_image", "id"))?.let { icon ->
            icon.setImageDrawable(ContextCompat.getDrawable(context, Utils.getResId("ic_attachment_white_24dp", "drawable")))
            icon.setColorFilter(tint)
        }
        row.findViewById<TextView>(Utils.getResId("display_name", "id"))?.text = file.name
        row.findViewById<TextView>(Utils.getResId("subtitle_text", "id"))?.text = Formatter.formatShortFileSize(context, file.size)
        row.findViewById<ImageView>(Utils.getResId("failed_alert_icon", "id"))?.let { remove ->
            remove.setImageDrawable(ContextCompat.getDrawable(context, Utils.getResId("ic_clear_white_24dp", "drawable")))
            remove.setColorFilter(tint)
            remove.setPadding(dp(6), dp(6), dp(6), dp(6))
            remove.layoutParams = remove.layoutParams.apply {
                width = dp(36)
                height = dp(36)
            }
            remove.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            remove.contentDescription = "Remove ${file.name}"
            remove.setOnClickListener { onRemove(row) }
        }
        return row
    }

    /**
     * A color: Discord's own dropdown box with the picked color and its code, which opens Discord's color picker (as
     * for role colors). The picker's Reset goes back to [default], or to no color when the field can be left empty.
     */
    private fun color(label: String, description: String?, customId: String, default: Int?, required: Boolean): Field {
        container.addView(header(label))
        description?.let { container.addView(describe(it)) }
        val box = LayoutInflater.from(context).inflate(Utils.getResId("widget_chat_list_bot_ui_select_component", "layout"), container, false)
        (box as? ConstraintLayout)?.maxWidth = Int.MAX_VALUE
        // Only used for several picks, and while a dropdown's pick is being sent.
        box.findViewById<View>(Utils.getResId("select_component_selections_root", "id"))?.visibility = View.GONE
        box.findViewById<View>(Utils.getResId("select_component_loading", "id"))?.visibility = View.GONE
        val swatch = box.findViewById<View>(Utils.getResId("select_component_selection_icon", "id"))
        val code = box.findViewById<TextView>(Utils.getResId("select_component_selection_text", "id"))
        var picked = default
        fun show() {
            val color = picked
            swatch.visibility = if (color == null) View.GONE else View.VISIBLE
            if (color != null) {
                swatch.background = GradientDrawable().apply {
                    setColor(color or OPAQUE)
                    cornerRadius = dp(4).toFloat()
                }
            }
            code.text = if (color == null) "Pick a color" else String.format(Locale.ROOT, "#%06X", color and 0xFFFFFF)
            code.setTextColor(ThemeUi.color(context, if (color == null) "colorInteractiveNormal" else "colorTextNormal", Color.LTGRAY))
        }
        show()
        box.setOnClickListener {
            val title = Utils.getResId("pick_a_color", "string")
            val picker = ColorPickerUtils.INSTANCE.buildColorPickerDialog(context, title, (picked ?: BLURPLE) or OPAQUE)
            picker.k = object : ColorPicked {
                override fun onColorSelected(dialogId: Int, color: Int) {
                    picked = color and 0xFFFFFF
                    show()
                }

                override fun onColorReset(dialogId: Int) {
                    picked = if (required) default else null
                    show()
                }

                override fun onDialogDismissed(dialogId: Int) {}
            }
            picker.show(context.supportFragmentManager, "FixesFormColor")
        }
        container.addView(
            box,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            },
        )
        val field = object : Field() {
            override fun problem(): String? = if (required && picked == null) "$label: pick a color." else null

            override fun answer() = JSONObject().put("type", COLOR_PICKER).put("custom_id", customId).put("value", picked ?: JSONObject.NULL)
        }
        fields.add(field)
        return field
    }

    /** Picking users, roles or channels: not available here yet; sent empty. */
    private fun unsupported(label: String, description: String?, type: Int, customId: String, required: Boolean): Field {
        container.addView(header(label))
        description?.let { container.addView(describe(it)) }
        container.addView(describe("Picking users, roles or channels isn't available in this version of Discord yet."))
        val field = object : Field() {
            override fun problem(): String? = if (required) "$label can't be answered in this version of Discord." else null

            override fun answer() = JSONObject().put("type", type).put("custom_id", customId).put("values", JSONArray())
        }
        fields.add(field)
        return field
    }

    // endregion

    // region views

    /** The form field's own section header (its "label" view). */
    private fun header(text: String): View {
        val root = LayoutInflater.from(context).inflate(Utils.getResId("bot_uikit_text_input", "layout"), container, false) as ViewGroup
        val label = root.findViewById<TextView>(Utils.getResId("label", "id"))
        root.removeView(label)
        label.text = text
        label.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(16)
        }
        return label
    }

    /** A label's description: the header's view, smaller and in the muted text color. */
    private fun describe(text: String): View {
        val view = header(text) as TextView
        view.isAllCaps = false
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        val muted = Utils.getResId("colorTextMuted", "attr")
        view.setTextColor(if (muted != 0) ColorCompat.getThemedColor(context, muted) else Color.GRAY)
        (view.layoutParams as LinearLayout.LayoutParams).topMargin = dp(2)
        return view
    }

    /** Text in a form, as in a message. */
    private fun markdown(content: String): View {
        val root = LayoutInflater.from(context).inflate(Utils.getResId("widget_chat_list_adapter_item_text", "layout"), container, false) as ViewGroup
        val view = root.findViewById<SimpleDraweeSpanTextView>(Utils.getResId("chat_list_adapter_item_text", "id"))
        (view.parent as ViewGroup).removeView(view)
        view.visibility = View.VISIBLE
        view.setPadding(0, 0, 0, 0)
        view.setDraweeSpanStringBuilder(V2Views.markdown(context, content, 0L))
        view.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(12)
        }
        return view
    }

    private fun dp(value: Int) = (value * context.resources.displayMetrics.density + 0.5f).toInt()

    // endregion

    companion object {
        const val ACTION_ROW = 1
        const val STRING_SELECT = 3
        const val TEXT_INPUT = 4
        const val TEXT_DISPLAY = 10
        const val LABEL = 18
        const val FILE_UPLOAD = 19
        const val RADIO_GROUP = 21
        const val CHECKBOX_GROUP = 22
        const val CHECKBOX = 23
        const val COLOR_PICKER = 28

        private const val OPAQUE = 0xFF000000.toInt()

        /** What the color picker starts at when no color is picked yet. */
        private const val BLURPLE = 0x5865F2

        /** The most files one field takes. */
        const val MAX_FILES = 10
    }
}
