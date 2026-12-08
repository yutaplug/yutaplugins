package com.github.yutaplug.fixes.forumbrowse

import android.annotation.SuppressLint
import android.content.Context
import android.content.ContextWrapper
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.aliucord.Utils
import com.aliucord.fragments.SelectDialog
import com.discord.views.SearchInputView
import com.github.yutaplug.fixes.ThemeUi

/**
 * The bar under a forum's title: Discord's search box, then Sort and Tags buttons (copies of the pill a stage
 * invite's listener count is drawn in). A button turns blue while it changes the list.
 */
@SuppressLint("ViewConstructor")
internal class FilterBar(context: Context, private val fix: ForumBrowseFix) : LinearLayout(context) {
    private var forumId = 0L

    /** The text is being set for another forum, not typed. */
    private var settingText = false

    private val box = SearchInputView(context, null)
    private val field = box.editText as EditText
    private val sortButton: TextView
    private val tagsButton: TextView
    private var shownSort: String? = null
    private var shownTags: String? = null

    init {
        orientation = VERTICAL
        val side = ThemeUi.dp(context, 16)
        box.setHint("Search posts")
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

            override fun afterTextChanged(text: Editable?) {
                val now = text?.toString() ?: ""
                box.b(now)
                if (!settingText && forumId != 0L) fix.typed(forumId, now)
            }
        })
        addView(box)
        (box.layoutParams as? MarginLayoutParams)?.setMargins(side, ThemeUi.dp(context, 4), side, ThemeUi.dp(context, 4))

        val row = LinearLayout(context)
        row.orientation = HORIZONTAL
        row.setPadding(side, ThemeUi.dp(context, 4), side, ThemeUi.dp(context, 8))
        sortButton = pill("ic_sort_white_24dp")
        sortButton.setOnClickListener { pickSort() }
        tagsButton = pill("ic_filter_list_white_24dp")
        tagsButton.setOnClickListener { if (forumId != 0L) fix.openTags(it, forumId) }
        row.addView(sortButton)
        row.addView(tagsButton)
        addView(row)
    }

    /** Shows [forumId]'s search and choices (the screen shows another forum when another is picked). */
    fun bind(forumId: Long) {
        if (forumId != this.forumId) {
            this.forumId = forumId
            val query = fix.filterOf(forumId)?.query ?: ""
            if (field.text.toString() != query) {
                settingText = true
                field.setText(query)
                settingText = false
            }
        }
        refresh()
    }

    fun refresh() {
        if (forumId == 0L) return
        val filter = fix.filterOf(forumId)
        val byCreation = filter?.byCreation == true
        val sortName = context.getString(Utils.getResId(if (byCreation) "forum_sort_creation" else "forum_sort_activity", "string"))
        show(sortButton, "Sort: $sortName", byCreation, shownSort)?.let { shownSort = it }

        val hasTags = fix.tagsOf(forumId).isNotEmpty()
        val tagsVisibility = if (hasTags) VISIBLE else GONE
        if (tagsButton.visibility != tagsVisibility) tagsButton.visibility = tagsVisibility
        val picked = filter?.tags?.size ?: 0
        val tagsName = context.getString(Utils.getResId("forum_tags", "string"))
        show(tagsButton, if (picked > 0) "$tagsName · $picked" else tagsName, picked > 0, shownTags)?.let { shownTags = it }
    }

    /** Sets a button's text and look, only when they changed (a new icon lays the screen out again). */
    private fun show(button: TextView, text: String, active: Boolean, shown: String?): String? {
        val key = "$active$text"
        if (key == shown) return null
        button.text = text
        val color = if (active) Color.WHITE else ThemeUi.color(context, "colorInteractiveNormal", Color.GRAY)
        button.setTextColor(color)
        button.backgroundTintList = if (active) ColorStateList.valueOf(brand()) else null
        val drawables = button.compoundDrawablesRelative
        drawables[0]?.setTint(color)
        drawables[2]?.setTint(color)
        return key
    }

    private fun brand(): Int = try {
        ContextCompat.getColor(context, Utils.getResId("brand_500", "color"))
    } catch (_: Throwable) {
        0xFF5865F2.toInt()
    }

    private fun pill(iconName: String): TextView {
        val source = LayoutInflater.from(context)
            .inflate(Utils.getResId("widget_chat_list_adapter_item_stage_invite", "layout"), this, false)
        val pill = source.findViewById<TextView>(Utils.getResId("item_listeners_count", "id"))
        (pill.parent as? ViewGroup)?.removeView(pill)
        val params = LayoutParams(LayoutParams.WRAP_CONTENT, ThemeUi.dp(context, 32))
        params.marginEnd = ThemeUi.dp(context, 8)
        pill.layoutParams = params
        pill.setPadding(ThemeUi.dp(context, 10), 0, ThemeUi.dp(context, 8), 0)
        pill.setCompoundDrawablesRelative(icon(iconName, 18), null, icon("ic_arrow_drop_down_white_18dp", 18), null)
        return pill
    }

    private fun icon(name: String, sizeDp: Int): Drawable? {
        val id = Utils.getResId(name, "drawable")
        if (id == 0) return null
        val drawable = ContextCompat.getDrawable(context, id)?.mutate() ?: return null
        val size = ThemeUi.dp(context, sizeDp)
        drawable.setBounds(0, 0, size, size)
        return drawable
    }

    private fun pickSort() {
        val forum = forumId
        if (forum == 0L) return
        val activity = activity() ?: return
        val choices = arrayOf(
            context.getString(Utils.getResId("forum_sort_activity", "string")),
            context.getString(Utils.getResId("forum_sort_creation", "string")),
        )
        SelectDialog().apply {
            title = "Sort by"
            items = choices
            onResultListener = { which -> fix.setSort(forum, which == 1) }
        }.show(activity.supportFragmentManager, "ForumSort")
    }

    private fun activity(): FragmentActivity? {
        var current: Context? = context
        while (current != null) {
            if (current is FragmentActivity) return current
            current = (current as? ContextWrapper)?.baseContext
        }
        return Utils.appActivity
    }
}
