package com.github.yutaplug.fixes.reportmenus

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.FragmentActivity
import com.aliucord.Utils
import com.aliucord.fragments.SelectDialog
import com.discord.views.CheckedSetting
import com.discord.widgets.mobile_reports.ReportsMenuNode
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.copytoast.CopiedMessage
import org.json.JSONObject
import java.util.Locale
import b.a.k.b as DiscordText

/**
 * What a report node has that 126.21 doesn't draw, placed as in newer Discord and made of 126.21's own report screen
 * views: texts and phone numbers above the previews; radio buttons, notices and country pickers under the
 * checkboxes; and "Learn More" links under the choices.
 */
internal class ReportQuestions(
    private val screen: ReportsMenuNode,
    private val state: ReportMenuState,
    val nodeId: Int,
    private val changed: () -> Unit,
) {
    private val context: Context = screen.context
    private val inflater = LayoutInflater.from(context)
    private val questions = state.questions(nodeId)
    private val picked = state.answersOf(nodeId)
    private val added = ArrayList<View>()

    /** Notices, each with the answer it waits for (or none, always shown). */
    private val notices = ArrayList<Pair<View, JSONObject?>>()

    init {
        val above = column("mobile_reports_node_info_box")
        val middle = column("mobile_reports_multiselect")
        val below = column("mobile_reports_node_child_list")
        val links = ArrayList<JSONObject>()
        for (question in questions) {
            val data = question.optJSONObject("data") ?: JSONObject()
            // Newer Discord leaves out texts it has no translation for.
            when (question.optString("type")) {
                "text" -> if (data.optBoolean("is_localized")) {
                    data.text("header")?.let { above.addView(title(it)) }
                    data.text("body")?.let { above.addView(paragraph(it)) }
                }
                "text_line_resource" -> if (data.optBoolean("is_localized")) phone(above, data)
                "radio_group" -> radios(middle, question, data)
                "inline_notice" -> notice(middle, data)
                "country_select" -> countries(middle, question, data)
                "external_link" -> if (data.optBoolean("is_localized")) links.add(data)
            }
        }
        if (links.isNotEmpty()) {
            if (links.none { it.optBoolean("is_header_hidden") }) below.addView(title("Learn More"))
            for (link in links) link(below, link)
        }
        updateNotices()
    }

    fun remove() {
        for (view in added) (view.parent as? ViewGroup)?.removeView(view)
        added.clear()
    }

    /** Whether newer Discord would let you go on: every required question answered. [ticked] are the checkbox keys. */
    fun answered(ticked: Collection<String>?): Boolean {
        for (question in questions) {
            val required = question.optBoolean("should_submit_data")
            when (question.optString("type")) {
                "radio_group", "country_select" -> if (required && picked[question.optString("name")] == null) return false
                "checkbox" -> {
                    val keys = ticked ?: emptyList()
                    if (required && keys.isEmpty()) return false
                    if (question.optBoolean("require_all_options")) {
                        val rows = question.optJSONArray("data")
                        var index = 0
                        while (rows != null && index < rows.length()) {
                            val key = rows.optJSONArray(index++)?.optString(0) ?: continue
                            if (key !in keys) return false
                        }
                    }
                }
            }
        }
        return true
    }

    private fun answer(name: String, value: String) {
        picked[name] = value
        updateNotices()
        changed()
    }

    /** A notice with `visible_when` shows only while that question has that answer. */
    private fun updateNotices() {
        for ((view, condition) in notices) {
            var show = true
            if (condition != null) {
                val name = condition.optString("element_name")
                val target = questions.firstOrNull {
                    if (name.isNotEmpty()) it.optString("name") == name else it.optString("type") == condition.optString("element_type")
                }
                show = target != null && picked[target.optString("name")] == condition.optString("value")
            }
            view.visibility = if (show) View.VISIBLE else View.GONE
        }
    }

    // region questions

    /** A heading, a text and a number to text (a helpline): tapping the number copies it. */
    private fun phone(column: LinearLayout, data: JSONObject) {
        data.text("title")?.let { column.addView(title(it)) }
        data.text("body")?.let { column.addView(paragraph(it)) }
        val number = data.text("sms") ?: return
        column.addView(
            choice(number) {
                Utils.setClipboard(number, number)
                CopiedMessage.show("Copied")
            },
        )
    }

    private fun radios(column: LinearLayout, question: JSONObject, data: JSONObject) {
        val name = question.optString("name")
        data.text("title")?.let { column.addView(asked(it, question.optBoolean("should_submit_data"))) }
        val buttons = ArrayList<CheckedSetting>()
        for (option in objects(data.optJSONArray("options"))) {
            val value = option.optString("value")
            // 126.21's radio rows, from its AutoMod report.
            val button = taken<CheckedSetting>("widget_report_issue_with_automod", "option1")
            button.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            button.setText(option.optString("label"))
            button.isChecked = picked[name] == value
            button.setOnCheckedListener { on ->
                when {
                    on && picked[name] != value -> {
                        // Saved before the others go off, so their listeners see it's not theirs.
                        picked[name] = value
                        for (other in buttons) if (other !== button && other.isChecked) other.isChecked = false
                        answer(name, value)
                    }
                    // Tapping the picked one again doesn't clear it.
                    !on && picked[name] == value -> button.isChecked = true
                }
            }
            buttons.add(button)
            column.addView(button)
        }
    }

    /** 126.21's info box from the top of the report screen. */
    private fun notice(column: LinearLayout, data: JSONObject) {
        val text = data.text("body") ?: return
        val box = taken<View>("view_reports_menu_node", "mobile_reports_node_info_box")
        DiscordText.o(box.named<TextView>("mobile_reports_node_info_text"), text, arrayOfNulls(0), null, 4)
        box.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { bottomMargin = ThemeUi.dp(context, 16) }
        column.addView(box)
        notices.add(box to data.optJSONObject("visible_when"))
    }

    /** A choice row showing the country picked; tapping it lists the countries by name, as newer Discord does. */
    private fun countries(column: LinearLayout, question: JSONObject, data: JSONObject) {
        val name = question.optString("name")
        val heading = data.text("title")
        heading?.let { column.addView(asked(it, question.optBoolean("should_submit_data"))) }
        val options = objects(data.optJSONArray("options")).map { it.optString("value") to countryName(it.optString("value"), it.optString("label")) }
            .sortedWith(Comparator { a, b -> a.second.compareTo(b.second, ignoreCase = true) })
        val row = inflater.inflate(Utils.getResId("view_mobile_reports_child", "layout"), column, false)
        val label = row.named<TextView>("mobile_reports_child_menu_title")
        fun showPicked() {
            label.text = options.firstOrNull { it.first == picked[name] }?.second ?: "Select a country"
        }
        showPicked()
        row.setOnClickListener {
            val activity = activity(row.context) ?: return@setOnClickListener
            val list = SelectDialog()
            list.title = heading ?: "Country"
            list.items = options.map { it.second }.toTypedArray()
            list.onResultListener = { which ->
                answer(name, options[which].first)
                showPicked()
            }
            list.show(activity.supportFragmentManager, "ReportCountry")
        }
        column.addView(row)
    }

    /** One of 126.21's choice rows, opening the link instead of a node. */
    private fun link(column: LinearLayout, data: JSONObject) {
        val url = data.text("url") ?: return
        val text = SpannableStringBuilder(data.text("link_text") ?: url)
        data.text("link_description")?.let {
            val from = text.length
            text.append('\n').append(it)
            text.setSpan(RelativeSizeSpan(0.85f), from, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        column.addView(
            choice(text) {
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                } catch (_: Exception) {
                    Utils.showToast("Could not open the link")
                }
            },
        )
    }

    // endregion

    // region views

    /** A column of this node's questions in the report screen's own list, right after [anchor]. */
    private fun column(anchor: String): LinearLayout {
        val after = screen.named<View>(anchor)
        val list = after.parent as ViewGroup
        val column = LinearLayout(context)
        column.orientation = LinearLayout.VERTICAL
        val side = ThemeUi.dp(context, 16)
        val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        params.leftMargin = side
        params.rightMargin = side
        list.addView(column, list.indexOfChild(after) + 1, params)
        added.add(column)
        return column
    }

    /** The report screen's small capital heading (as in "Server preview"). */
    private fun title(text: String): View {
        val view = taken<TextView>("view_reports_menu_node", "mobile_reports_node_directory_channel_preview_title")
        view.text = text
        view.visibility = View.VISIBLE
        view.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { bottomMargin = ThemeUi.dp(context, 8) }
        return view
    }

    /** The report screen's subheader, with Discord's formatting (bold, links). */
    private fun paragraph(text: String): View {
        val view = taken<TextView>("view_reports_menu_node", "mobile_reports_node_subheader")
        DiscordText.o(view, text, arrayOfNulls(0), null, 4)
        view.visibility = View.VISIBLE
        view.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { bottomMargin = ThemeUi.dp(context, 16) }
        return view
    }

    /** A question, with newer Discord's "*" when it has to be answered. */
    private fun asked(text: String, required: Boolean) = paragraph(if (required) "$text *" else text)

    private fun choice(text: CharSequence, onTap: () -> Unit): View {
        val row = inflater.inflate(Utils.getResId("view_mobile_reports_child", "layout"), screen, false)
        row.named<TextView>("mobile_reports_child_menu_title").text = text
        row.setOnClickListener { onTap() }
        return row
    }

    /** View [id] of Discord's [layout], taken out of it. */
    private fun <T : View> taken(layout: String, id: String): T {
        val view = inflater.inflate(Utils.getResId(layout, "layout"), screen, false).named<T>(id)
        (view.parent as? ViewGroup)?.removeView(view)
        return view
    }

    private fun <T : View> View.named(id: String): T = findViewById(Utils.getResId(id, "id"))

    private fun JSONObject.text(key: String): String? = if (isNull(key)) null else optString(key).takeIf { it.trim().isNotEmpty() }

    // endregion

    private companion object {
        /** The country's name in the app's language, as newer Discord shows it, or the menu's own label. */
        fun countryName(code: String, label: String): String {
            if (code.length == 2) {
                val name = Locale("", code).getDisplayCountry(Locale.getDefault())
                if (name.isNotEmpty() && !name.equals(code, ignoreCase = true)) return name
            }
            return if (label.isEmpty()) code else label
        }

        fun activity(context: Context): FragmentActivity? {
            var current = context
            while (current !is FragmentActivity) current = (current as? ContextWrapper)?.baseContext ?: return null
            return current
        }
    }
}
