package com.github.yutaplug.fixes.serversettings

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.fragments.SettingsPage
import com.discord.views.SearchInputView
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.onboarding.PickRow
import com.github.yutaplug.fixes.serverlinks.ServerPages
import java.util.Locale

private val logger = Logger("Fixes/ServerSettingsFix")

/** Discord's search box, with the page's margins. */
internal fun commandSearchBox(context: Context, hint: String, onType: (String) -> Unit): SearchInputView =
    SearchInputView(context, null).also { box ->
        box.setHint(hint)
        (box.editText as EditText).addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

            override fun afterTextChanged(text: Editable?) {
                val typed = text?.toString() ?: ""
                // Shows or hides the box's clear button.
                box.b(typed)
                onType(typed.trim().lowercase(Locale.ROOT))
            }
        })
        val side = ThemeUi.dp(context, 12)
        box.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { setMargins(side, ThemeUi.dp(context, 4), side, ThemeUi.dp(context, 8)) }
    }

/**
 * Who can use an app's commands in a server, and where: newer Discord's Command Permissions. Its commands are listed
 * below, each with a [CommandPage] of its own.
 */
internal class AppCommandsPage(private val app: ServerApp) : SettingsPage() {
    private class Row(val command: ServerCommand, val row: PickRow)

    private val commands = AppCommands(app.guildId, app.applicationId, app.name)
    private var open = false
    private var editor: OverrideEditor? = null
    private val rows = ArrayList<Row>()
    private var query = ""

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        open = true
        ServerPages.prepare(linearLayout)
        setActionBarTitle("Command permissions")
        setActionBarSubtitle(app.name)
        val status = ServerPages.note(linearLayout.context, "Loading commands…")
        addView(status)
        ServerPages.load(
            { commands.load() },
            { if (open) show() },
            { e ->
                logger.error("Couldn't load the commands of ${app.name}", e)
                if (open) status.text = "Couldn't load the commands: ${e.message}"
            },
        )
    }

    override fun onDestroyView() {
        open = false
        commands.onSaved = null
        editor?.close()
        editor = null
        rows.clear()
        super.onDestroyView()
    }

    private fun show() {
        val context = linearLayout.context
        linearLayout.removeAllViews()
        rows.clear()
        addView(ServerPages.note(context, "Choose which roles, members and channels can use this app's commands. Changes are saved right away."))
        editor = OverrideEditor(context, commands, null).also { addView(it.view) }
        addView(ServerPages.header(context, "Commands"))
        if (commands.commands.isEmpty()) {
            addView(ServerPages.note(context, "This app has no commands."))
            return
        }
        addView(ServerPages.note(context, "Tap a command to give it permissions of its own, which count instead of the ones above."))
        addView(commandSearchBox(context, "Search commands") { typed -> search(typed) })
        val card = PickRow.card(context)
        addView(card)
        val slash = PickRow.discordIcon(context, "ic_slash_command_24dp", ThemeUi.color(context, "colorInteractiveNormal", Color.LTGRAY))
        commands.onSaved = { for (row in rows) describe(row) }
        addRows(card, slash)
    }

    /** A few at a time, so an app with a hundred commands opens at once. */
    private fun addRows(card: LinearLayout, slash: Drawable?) {
        if (!open) return
        val until = Math.min(rows.size + ROWS_AT_ONCE, commands.commands.size)
        while (rows.size < until) {
            val command = commands.commands[rows.size]
            val row = PickRow(card.context, command.title, command.about)
            row.check.visibility = View.GONE
            row.description.maxLines = 2
            row.description.ellipsize = TextUtils.TruncateAt.END
            row.icon.setImageDrawable(slash?.constantState?.newDrawable()?.mutate() ?: slash)
            row.view.setOnClickListener { Utils.openPageWithProxy(it.context, CommandPage(commands, command)) }
            val made = Row(command, row)
            describe(made)
            rows.add(made)
            card.addView(row.view)
        }
        filter()
        if (rows.size < commands.commands.size) Utils.mainThread.post { addRows(card, slash) }
    }

    private fun describe(row: Row) {
        row.row.description.text = if (row.command.overrides.isEmpty()) row.command.about else "Has overrides • ${row.command.about}"
    }

    private fun search(typed: String) {
        query = typed.removePrefix("/")
        filter()
    }

    private fun filter() {
        var last: PickRow? = null
        for (item in rows) {
            val shown = query.isEmpty() || item.command.title.lowercase(Locale.ROOT).contains(query)
            item.row.view.visibility = if (shown) View.VISIBLE else View.GONE
            if (!shown) continue
            last?.lineShown = true
            item.row.lineShown = false
            last = item.row
        }
    }

    private companion object {
        const val ROWS_AT_ONCE = 20
    }
}

/** The overrides of one command. */
internal class CommandPage(private val app: AppCommands, private val command: ServerCommand) : SettingsPage() {
    private var editor: OverrideEditor? = null

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        val context = linearLayout.context
        ServerPages.prepare(linearLayout)
        setActionBarTitle(command.title)
        setActionBarSubtitle(app.appName)
        addView(ServerPages.note(context, command.about))
        val needed = command.defaults
        if (needed != null) {
            val names = CommandRules.permissionNames(needed)
            addView(
                ServerPages.note(
                    context,
                    "Members need ${if (names.size > 1) "these permissions" else "this permission"} to use this command: " +
                        "${names.joinToString(", ")}. To let others use it, allow roles or members below.",
                ),
            )
        }
        editor = OverrideEditor(context, app, command).also { addView(it.view) }
        addView(
            ServerPages.note(
                context,
                "✓ allows and ✗ denies. The button in the middle takes the override away, so the app's own permissions count again.",
            ),
        )
    }

    override fun onDestroyView() {
        editor?.close()
        editor = null
        super.onDestroyView()
    }
}
