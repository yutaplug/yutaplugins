package com.github.yutaplug.fixes.messageapps

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.widgets.BottomSheet
import com.discord.utilities.images.MGImages
import com.discord.views.SearchInputView
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.slashcommands.CommandIndex
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.lytefast.flexinput.R
import org.json.JSONObject

/**
 * The apps that can be used on a message or a user here, like newer Discord's Apps menu: their message (or user)
 * commands, with the app's icon and name. With [grouped], an app with two or more actions is one row that opens to
 * list them. A search box at the bottom (it stays there while the list scrolls) filters apps and actions. Built from
 * Discord's select menu sheet (its header and its rows).
 */
internal class AppsSheet(private val target: AppTarget? = null, private val grouped: Boolean = true) : BottomSheet() {
    private val logger = Logger("Fixes/MessageApps")

    private lateinit var list: LinearLayout
    private lateinit var status: TextView
    private var footer: View? = null

    @Volatile private var open = false

    private var apps: List<CommandIndex.App> = emptyList()
    private var query = ""

    /** Ids of the grouped apps opened by a tap. */
    private val openApps = HashSet<String>()

    override fun onViewCreated(view: View, bundle: Bundle?) {
        super.onViewCreated(view, bundle)
        val at = target
        if (at == null) {
            // Android brought the sheet back without what it was for (after the app was closed in the background).
            dismiss()
            return
        }
        open = true
        val context = requireContext()
        header(context, at)?.let { addView(it) }
        status = TextView(context, null, 0, R.i.UiKit_Settings_Item_SubText).apply {
            text = "Loading apps…"
            background = null
        }
        addView(status)
        list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        addView(list)
        searchFooter(context)?.let { bar ->
            footer = bar
            view.post { if (open) attachFooter(view, bar) }
        }
        load(at)
    }

    override fun onDestroyView() {
        open = false
        super.onDestroyView()
    }

    /** The select menu sheet's header: "Apps", and what they'd be used on. Its Select button isn't needed. */
    private fun header(context: Context, at: AppTarget): View? = try {
        val sheet = LayoutInflater.from(context)
            .inflate(Utils.getResId("widget_select_component_bottom_sheet", "layout"), null) as ViewGroup
        val header = sheet.findViewById<ViewGroup>(Utils.getResId("widget_sheet_component_bottom_sheet_header", "id"))
        sheet.removeView(header)
        header.findViewById<TextView>(Utils.getResId("widget_sheet_component_bottom_sheet_placeholder", "id"))?.text = "Apps"
        header.findViewById<TextView>(Utils.getResId("widget_sheet_component_bottom_sheet_subtitle", "id"))?.apply {
            text = at.label
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            visibility = if (at.label.isEmpty()) View.GONE else View.VISIBLE
        }
        // Kept (invisible) for the header's height: its padding is what spaces the title.
        header.findViewById<View>(Utils.getResId("widget_sheet_component_bottom_sheet_select", "id"))?.apply {
            visibility = View.INVISIBLE
            isClickable = false
        }
        header
    } catch (e: Throwable) {
        logger.error("Couldn't build the header", e)
        null
    }

    private fun load(at: AppTarget) {
        Utils.threadPool.execute {
            val loaded = try {
                CommandIndex.appsAt(at.place(), refresh = true, commandType = at.commandType)
            } catch (e: Throwable) {
                logger.error("Couldn't load the apps", e)
                CommandIndex.Loaded(emptyList(), false)
            }
            Utils.mainThread.post { if (open) show(at, loaded) }
        }
    }

    private fun show(at: AppTarget, loaded: CommandIndex.Loaded) {
        apps = loaded.apps
        var count = 0
        for (app in loaded.apps) count += app.commands.size
        if (count == 0) {
            status.text = when {
                !loaded.complete -> "Couldn't load the apps. Try again in a moment."
                at.commandType == CommandIndex.MESSAGE_COMMAND -> "No apps can be used on messages here."
                else -> "No apps can be used on users here."
            }
            return
        }
        footer?.visibility = View.VISIBLE
        render()
    }

    // region list

    /**
     * Lists the apps for the current search: each action as a row, or (grouped) one row for an app with two or more
     * actions, which opens to list them. While searching, the groups with a match are open.
     */
    private fun render() {
        val context = list.context
        list.removeAllViews()
        val wanted = query.lowercase()
        val rows = ArrayList<View>()
        for (app in apps) {
            val appMatches = wanted.isEmpty() || app.name.lowercase().contains(wanted)
            val commands = if (appMatches) {
                app.commands
            } else {
                app.commands.filter { it.optString("name").lowercase().contains(wanted) }
            }
            if (commands.isEmpty()) continue
            if (!grouped || commands.size < 2) {
                for (command in commands) row(context, app, command, inGroup = false)?.let { rows.add(it) }
                continue
            }
            val opened = wanted.isNotEmpty() || openApps.contains(app.id)
            groupRow(context, app, commands.size, opened)?.let { rows.add(it) }
            if (opened) for (command in commands) row(context, app, command, inGroup = true)?.let { rows.add(it) }
        }
        for ((index, row) in rows.withIndex()) {
            // The divider that starts after the icon, as Discord's sheet does for rows with one; none under the last.
            row.findViewById<View>(Utils.getResId("select_component_sheet_item_divider_icon", "id"))
                ?.visibility = if (index == rows.size - 1) View.GONE else View.VISIBLE
            list.addView(row)
        }
        if (rows.isEmpty()) {
            status.visibility = View.VISIBLE
            status.text = "No apps or actions match \"$query\""
        } else {
            status.visibility = View.GONE
        }
    }

    private fun inflateRow(context: Context): View? = try {
        LayoutInflater.from(context)
            .inflate(Utils.getResId("widget_select_component_bottom_sheet_item", "layout"), list, false)
    } catch (e: Throwable) {
        logger.error("Couldn't build a row", e)
        null
    }

    /** An app with several actions: its icon and name, how many, and an arrow (in the row's checkbox) to open it. */
    private fun groupRow(context: Context, app: CommandIndex.App, actions: Int, opened: Boolean): View? {
        val row = inflateRow(context) ?: return null
        fun <T : View> part(name: String): T? = row.findViewById(Utils.getResId(name, "id"))
        part<TextView>("select_component_sheet_item_title")?.text = app.name
        part<TextView>("select_component_sheet_item_description")?.text = "$actions actions"
        part<View>("select_component_sheet_item_divider")?.visibility = View.GONE
        part<CompoundButton>("select_component_sheet_item_selected")?.apply {
            val arrow = Utils.getResId("ic_chevron_down_white_12dp", "drawable")
            if (arrow != 0) {
                setButtonDrawable(arrow)
                buttonTintList = ColorStateList.valueOf(ThemeUi.color(context, "colorInteractiveNormal", Color.GRAY))
                rotation = if (opened) 180f else 0f
            } else {
                visibility = View.GONE
            }
        }
        icon(context, part("select_component_sheet_item_icon"), app)
        row.contentDescription = "${app.name}, $actions actions, " + if (opened) "open" else "closed"
        row.setOnClickListener {
            if (!openApps.remove(app.id)) openApps.add(app.id)
            render()
        }
        return row
    }

    /** One action: a row of Discord's select menu sheet, with the app's icon, the action and the app's name. */
    private fun row(context: Context, app: CommandIndex.App, command: JSONObject, inGroup: Boolean): View? {
        val row = inflateRow(context) ?: return null
        fun <T : View> part(name: String): T? = row.findViewById(Utils.getResId(name, "id"))
        part<TextView>("select_component_sheet_item_title")?.apply {
            text = command.optString("name")
            // Without the app's name under it, the title keeps the row's height on its own.
            if (inGroup) setPadding(paddingLeft, paddingTop, paddingRight, paddingTop)
        }
        part<TextView>("select_component_sheet_item_description")?.apply {
            if (inGroup) visibility = View.GONE else text = app.name
        }
        part<View>("select_component_sheet_item_selected")?.visibility = View.GONE
        part<View>("select_component_sheet_item_divider")?.visibility = View.GONE
        val icon = part<SimpleDraweeView>("select_component_sheet_item_icon")
        if (inGroup) {
            // In an open group, the actions line up under the app's name, without repeating its icon.
            icon?.visibility = View.INVISIBLE
            row.setPadding(row.paddingLeft + ThemeUi.dp(context, 16), row.paddingTop, row.paddingRight, row.paddingBottom)
        } else {
            icon(context, icon, app)
        }
        row.setOnClickListener { use(app, command) }
        return row
    }

    private fun icon(context: Context, view: SimpleDraweeView?, app: CommandIndex.App) {
        view ?: return
        MGImages.setRoundingParams(view, ThemeUi.dp(context, 12).toFloat(), true, null, null, null)
        MGImages.setImage(view, iconUrl(app))
    }

    // endregion

    // region search

    /** Discord's own search box, in a footer that stays at the bottom of the sheet while the list scrolls. */
    private fun searchFooter(context: Context): View? = try {
        val box = SearchInputView(context, null)
        box.setHint("Search apps and actions")
        val field = box.editText as EditText
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

            override fun afterTextChanged(text: Editable?) {
                val typed = text?.toString() ?: ""
                box.b(typed)
                val wanted = typed.trim()
                if (wanted == query) return
                query = wanted
                if (apps.isNotEmpty()) render()
            }
        })
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ThemeUi.color(context, "colorBackgroundPrimary", Color.DKGRAY))
            addView(
                View(context).apply {
                    setBackgroundColor(ThemeUi.color(context, "colorBackgroundModifierAccent", Color.GRAY))
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1),
            )
            val side = ThemeUi.dp(context, 12)
            addView(
                box,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { setMargins(side, side, side, side) },
            )
            // Shown once there are apps to search.
            visibility = View.GONE
        }
    } catch (e: Throwable) {
        logger.error("Couldn't add the search box", e)
        null
    }

    /**
     * Puts the footer under the sheet's scrolling list, once the sheet's view is in its dialog: the list shrinks to
     * leave room for it. The sheet opens fully so the footer is on screen, and the dialog makes room for the keyboard.
     */
    @Suppress("DEPRECATION") // ADJUST_RESIZE is still what makes room for the keyboard before Android 11.
    private fun attachFooter(root: View, bar: View) {
        try {
            val container = root.parent as? ViewGroup ?: return
            val index = container.indexOfChild(root)
            val params = root.layoutParams
            container.removeView(root)
            val column = LinearLayout(root.context).apply { orientation = LinearLayout.VERTICAL }
            column.addView(
                root,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            column.addView(
                bar,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
            container.addView(column, index, params)
            dialog?.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            BottomSheetBehavior.from(container).state = BottomSheetBehavior.STATE_EXPANDED
            liftAboveKeyboard(column, bar)
        } catch (e: Throwable) {
            logger.warn("Couldn't place the search box: $e")
        }
    }

    /**
     * Keeps the search box above the keyboard. Whether Android moves the sheet for the keyboard depends on the phone
     * (edge to edge windows aren't resized), so this measures where the box actually is: when the keyboard covers it,
     * the box alone is moved up by exactly that much (a translation, over the end of the list), and the list gets as
     * much space at its end so its last rows can still be scrolled to. Where Android already made room, nothing
     * overlaps and nothing moves.
     *
     * Lifting it with padding on the whole column changed the sheet's size, so its position, so the next measurement:
     * on some phones it was lifted twice, leaving a keyboard-sized gap between the list and the search box.
     */
    private fun liftAboveKeyboard(column: LinearLayout, bar: View) {
        val decor = dialog?.window?.decorView ?: return
        val visible = android.graphics.Rect()
        val at = IntArray(2)
        val threshold = ThemeUi.dp(column.context, 100)
        val listener = android.view.ViewTreeObserver.OnGlobalLayoutListener {
            if (!bar.isShown) return@OnGlobalLayoutListener
            // All on screen coordinates, which the visible frame uses.
            decor.getWindowVisibleDisplayFrame(visible)
            decor.getLocationOnScreen(at)
            // Small gaps are the navigation bar, which the sheet already sits above: no keyboard.
            val keyboard = at[1] + decor.height - visible.bottom
            var lift = 0
            if (keyboard > threshold) {
                bar.getLocationOnScreen(at)
                // Where its bottom would be without the lift (the location includes the translation).
                val bottom = at[1] - bar.translationY.toInt() + bar.height
                lift = Math.max(0, Math.min(keyboard, bottom - visible.bottom))
            }
            if (bar.translationY != -lift.toFloat()) bar.translationY = -lift.toFloat()
            if (::list.isInitialized && list.paddingBottom != lift) list.setPadding(0, 0, 0, lift)
        }
        decor.viewTreeObserver.addOnGlobalLayoutListener(listener)
        column.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}

            override fun onViewDetachedFromWindow(v: View) {
                decor.viewTreeObserver.removeOnGlobalLayoutListener(listener)
            }
        })
    }

    // endregion

    private fun use(app: CommandIndex.App, command: JSONObject) {
        val at = target ?: return
        dismiss()
        Utils.threadPool.execute {
            val error = AppInteraction.send(at, app, command)
            if (error != null) Utils.mainThread.post { Utils.showToast("Couldn't use ${app.name}: $error") }
        }
    }

    /** The app's icon; else its bot's avatar; else Discord's default avatar. */
    private fun iconUrl(app: CommandIndex.App): String {
        val icon = app.json.optString("icon")
        if (icon.isNotEmpty() && icon != "null") return "https://cdn.discordapp.com/app-icons/${app.id}/$icon.png?size=64"
        val bot = app.json.optJSONObject("bot")
        val avatar = bot?.optString("avatar") ?: ""
        if (avatar.isNotEmpty() && avatar != "null") {
            return "https://cdn.discordapp.com/avatars/${bot!!.optString("id", app.id)}/$avatar.png?size=64"
        }
        return "https://cdn.discordapp.com/embed/avatars/0.png"
    }
}
