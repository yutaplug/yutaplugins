package com.github.yutaplug.fixes.newserversettings.automod

import android.content.Context
import android.content.res.Resources
import android.graphics.Color
import android.text.InputFilter
import android.text.InputType
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.fragments.ConfirmDialog
import com.aliucord.fragments.InputDialog
import com.aliucord.fragments.SelectDialog
import com.aliucord.fragments.SettingsPage
import com.aliucord.views.TextInput
import com.discord.api.guild.GuildFeature
import com.discord.stores.StoreStream
import com.discord.views.CheckedSetting
import com.github.yutaplug.fixes.CaptchaRequests
import com.github.yutaplug.fixes.FixOptionsPage
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.github.yutaplug.fixes.newserversettings.TargetPickerPage
import com.github.yutaplug.fixes.newserversettings.automod.AutoModWordsPage.WordList
import com.github.yutaplug.fixes.onboarding.PickRow
import com.github.yutaplug.fixes.serverlinks.ServerPages
import com.github.yutaplug.fixes.serversettings.CommandRules
import com.github.yutaplug.fixes.serversettings.CommandTargets
import com.github.yutaplug.fixes.updater.UpdaterUi
import org.json.JSONArray
import org.json.JSONObject
import rx.functions.Func0

/** Makes or changes one AutoMod [rule]. [onDone] gets it as Discord saved it, or null when it was deleted. */
internal class AutoModRulePage(
    private val guildId: Long,
    private val rule: AutoModRule,
    private val own: Resources?,
    private val onDone: (AutoModRule?) -> Unit,
) : SettingsPage() {
    private val logger = Logger("Fixes/NewServerSettings")
    private val kind = rule.kind!!
    private val isNew = rule.id == 0L
    private val targets = CommandTargets(guildId)
    private val canTimeOut = ((StoreStream.getPermissions().guildPermissions[guildId] ?: 0L) and (ADMINISTRATOR or TIME_OUT)) != 0L
    private var open = false
    private var sending = false

    private var name: EditText? = null
    private var save: MenuItem? = null
    private var roleCount: TextView? = null
    private var channelCount: TextView? = null

    /** The rule as it was opened, to tell whether something changed. */
    private val before: String

    init {
        // Discord refuses this from someone who can't time members out.
        if (isNew && !canTimeOut) rule.actions.remove(AutoModAction.QUARANTINE)
        before = rule.toJson().toString()
    }

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        open = true
        val context = linearLayout.context
        ServerPages.prepare(linearLayout)
        setActionBarTitle(kind.title)
        setActionBarSubtitle("AutoMod")
        addSave(context)
        addName(context)
        val card = PickRow.card(context)
        val enabled = switch(context, "Enable Rule", null, rule.enabled)
        enabled.setOnCheckedListener { rule.enabled = it }
        card.addView(enabled)
        addView(card)
        addWhatItFinds(context)
        addResponses(context)
        addExemptions(context)
        if (!isNew) addDelete(context)
        setOnBackPressed(
            Func0<Boolean> {
                readName()
                val stay = rule.toJson().toString() != before
                if (stay) askToDiscard()
                stay
            },
            0,
        )
    }

    override fun onDestroyView() {
        // Kept for when Android makes the view again.
        readName()
        open = false
        name = null
        save = null
        roleCount = null
        channelCount = null
        super.onDestroyView()
    }

    private fun addSave(context: Context) {
        val label = SpannableString("Save")
        label.setSpan(ForegroundColorSpan(ThemeUi.color(context, "colorTextLink", UpdaterUi.BRAND)), 0, label.length, 0)
        val item = headerBar.menu.add(Menu.NONE, View.generateViewId(), Menu.NONE, label)
        item.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        item.setOnMenuItemClickListener {
            save()
            true
        }
        save = item
    }

    private fun addName(context: Context) {
        addView(ServerPages.header(context, "Rule Name"))
        val input = TextInput(context, "Rule Name", rule.name)
        val side = ThemeUi.dp(context, 12)
        addView(input)
        input.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { setMargins(side, 0, side, ThemeUi.dp(context, 16)) }
        val box = input.editText
        box.isSaveEnabled = false
        box.setSingleLine(true)
        box.filters = arrayOf<InputFilter>(InputFilter.LengthFilter(AutoModRule.NAME_LENGTH))
        name = box
    }

    private fun readName() {
        name?.let { rule.name = it.text.toString().trim() }
    }

    // region what it finds

    private fun addWhatItFinds(context: Context) {
        val card = PickRow.card(context)
        if (kind.hasWords) {
            addWords(card, WordList.WORDS, "Choose your words", AutoModRule.MOST_WORDS, { rule.words }) { rule.words = it }
            addWords(card, WordList.PATTERNS, "Regex patterns (optional)", AutoModRule.MOST_PATTERNS, { rule.patterns }) { rule.patterns = it }
        }
        if (kind == AutoModKind.MENTIONS) addMentions(card)
        if (kind == AutoModKind.WORD_LISTS) {
            addView(ServerPages.header(context, words(context, "trigger_description", "Select the type of language")))
            addWordLists(card)
        }
        if (kind.mostAllowed > 0) {
            addWords(card, WordList.ALLOWED, "Allowed words (optional)", kind.mostAllowed, { rule.allowed }) { rule.allowed = it }
        }
        if (card.childCount > 0) addView(card)
    }

    private fun addWords(
        card: LinearLayout,
        list: WordList,
        title: String,
        most: Int,
        read: () -> List<String>,
        write: (List<String>) -> Unit,
    ) {
        val (row, shown) = FixOptionsPage.makeValueRow(card.context, title) { shown ->
            Utils.openPageWithProxy(
                card.context,
                AutoModWordsPage(list, read(), most) { all ->
                    // Only typed differently isn't a change.
                    if (HashSet(all) != HashSet(read())) write(all)
                    shown.text = countOf(read().size)
                },
            )
        }
        shown.text = countOf(read().size)
        card.addView(row)
    }

    private fun countOf(number: Int) = if (number == 0) "None" else number.toString()

    private fun addWordLists(card: LinearLayout) {
        val context = card.context
        for ((id, list) in LISTS) {
            val row = PickRow(context, words(context, "${list}_header", list), words(context, "${list}_subtitle", ""))
            row.withoutIcon()
            row.lineShown = true
            row.check.isChecked = id in rule.presets
            row.view.setOnClickListener {
                if (!rule.presets.remove(id)) rule.presets.add(id)
                row.check.isChecked = id in rule.presets
            }
            card.addView(row.view)
        }
    }

    /** Discord had these texts in 126.21 already, though not the page. */
    private fun words(context: Context, name: String, fallback: String): String {
        val id = ThemeUi.resourceId("guild_automod_default_keyword_list_$name", "string")
        return if (id == 0) fallback else context.getString(id)
    }

    private fun addMentions(card: LinearLayout) {
        val (row, shown) = FixOptionsPage.makeValueRow(card.context, "Unique mentions per message") { askForLimit(it) }
        shown.text = rule.mentionLimit.toString()
        card.addView(row)
        // Discord only does this in community servers.
        if (StoreStream.getGuilds().getGuild(guildId)?.hasFeature(GuildFeature.COMMUNITY) != true) return
        val raids = switch(
            card.context,
            "Enable mention raid detection",
            "Allow automatic detection of mention raids in the server.",
            rule.stopsRaids,
        )
        raids.setOnCheckedListener { rule.stopsRaids = it }
        card.addView(raids)
    }

    private fun askForLimit(shown: TextView) = ask(
        "Unique mentions per message",
        "How many different roles and members one message can mention, from 1 to ${AutoModRule.MOST_MENTIONS}.",
        rule.mentionLimit.toString(),
        InputType.TYPE_CLASS_NUMBER,
        2,
    ) { typed ->
        val limit = typed.toIntOrNull() ?: 0
        val fits = limit >= 1 && limit <= AutoModRule.MOST_MENTIONS
        if (fits) {
            rule.mentionLimit = limit
            shown.text = limit.toString()
        } else {
            Utils.showToast("Enter a number from 1 to ${AutoModRule.MOST_MENTIONS}")
        }
        fits
    }

    // endregion

    // region what it does

    private fun addResponses(context: Context) {
        addView(ServerPages.header(context, "Choose a response"))
        val card = PickRow.card(context)
        for ((at, action) in kind.actions.withIndex()) addResponse(card, action, at < kind.actions.size - 1)
        addView(card)
    }

    /** A row that turns [action] on and off, and one under it for its own setting while it's on. */
    private fun addResponse(card: LinearLayout, action: Int, line: Boolean) {
        val context = card.context
        val row = PickRow(context, AutoModAction.nameOf(action) ?: "", aboutOf(action))
        row.icon.setImageDrawable(ownIcon(context, AutoModAction.iconOf(action)))
        row.title.maxLines = 2
        row.lineShown = line
        var option: View? = null
        var shown: TextView? = null
        fun show() {
            val on = action in rule.actions
            row.check.isChecked = on
            option?.visibility = if (on) View.VISIBLE else View.GONE
            if (on) shown?.text = settingOf(action)
        }
        val needsMore = !canTimeOut && (action == AutoModAction.TIMEOUT || action == AutoModAction.QUARANTINE)
        CommandTargets.fade(needsMore, row.icon, row.title, row.description, row.check)
        row.view.setOnClickListener {
            when {
                needsMore -> Utils.showToast("You need the Timeout Members permission for this")
                rule.actions.remove(action) != null -> show()
                // It needs a channel, so it's only on once one is picked.
                action == AutoModAction.ALERT -> pickAlertChannel { show() }
                else -> {
                    if (action == AutoModAction.TIMEOUT) rule.timeoutSeconds = TIMES[0].first else rule.actions[action] = JSONObject()
                    show()
                }
            }
        }
        card.addView(row.view)
        val title = when (action) {
            AutoModAction.BLOCK -> "Custom message"
            AutoModAction.ALERT -> "Channel"
            AutoModAction.TIMEOUT -> "Duration"
            else -> null
        }
        if (title != null) {
            val made = FixOptionsPage.makeValueRow(context, title) {
                when {
                    needsMore -> Utils.showToast("You need the Timeout Members permission for this")
                    action == AutoModAction.BLOCK -> askForMessage { show() }
                    action == AutoModAction.ALERT -> pickAlertChannel { show() }
                    else -> pickTime { show() }
                }
            }
            option = made.first
            shown = made.second
            card.addView(made.first)
        }
        show()
    }

    private fun aboutOf(action: Int): String = when (action) {
        AutoModAction.BLOCK -> when (kind) {
            AutoModKind.MENTIONS -> "Block messages with an excessive # of unique mentions."
            AutoModKind.SPAM -> "Block messages with spam-like content from being posted."
            else -> "Block messages containing these words from being posted."
        }
        AutoModAction.ALERT -> "Sends an alert containing the flagged message to a chosen channel."
        AutoModAction.TIMEOUT -> "Temporarily disables a member's ability to send messages or join voice channels."
        else -> "Prevents a member from using text, voice, or other interactions."
    }

    private fun settingOf(action: Int): String = when (action) {
        AutoModAction.BLOCK -> rule.customMessage.let { if (it.isEmpty()) "None" else it }
        AutoModAction.ALERT -> targets.nameOf(rule.alertChannel, CommandRules.CHANNEL)?.let { "#$it" } ?: "Unknown channel"
        else -> TIMES.firstOrNull { it.first == rule.timeoutSeconds }?.second ?: AutoModRule.count(rule.timeoutSeconds, "second")
    }

    private fun askForMessage(then: () -> Unit) = ask(
        "Custom message",
        "Members see this when their message is blocked. Leave it empty for Discord's own.",
        rule.customMessage,
        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE,
        AutoModRule.MESSAGE_LENGTH,
    ) { typed ->
        rule.customMessage = typed.trim()
        then()
        true
    }

    private fun pickAlertChannel(then: () -> Unit) = Utils.openPageWithProxy(
        linearLayout.context,
        TargetPickerPage(guildId, "Alert channel", channels = true, before = emptySet(), most = 1, forAlerts = true) { picked ->
            picked.firstOrNull()?.let { rule.alertIn(it) }
            showExemptions()
            then()
        },
    )

    private fun pickTime(then: () -> Unit) {
        val manager = fragments() ?: return
        val dialog = SelectDialog()
        dialog.title = "Time out for"
        dialog.items = TIMES.map { it.second }.toTypedArray()
        dialog.onResultListener = { which ->
            rule.timeoutSeconds = TIMES[which].first
            then()
        }
        dialog.show(manager, "AutoModTime")
    }

    // endregion

    // region who it leaves alone

    private fun addExemptions(context: Context) {
        addView(
            ServerPages.header(
                context,
                if (kind.hasChannels) "Allow certain roles or channels (optional)" else "Allow certain roles (optional)",
            ),
        )
        val card = PickRow.card(context)
        roleCount = addExemption(card, "Roles", "new_icon_shielduser", false)
        if (kind.hasChannels) channelCount = addExemption(card, "Channels", "new_icon_text", true)
        showExemptions()
        addView(card)
        addView(ServerPages.note(context, "Members with Admin and Manage Server permissions are always excluded from filter rules."))
    }

    private fun addExemption(card: LinearLayout, title: String, icon: String, channels: Boolean): TextView {
        val context = card.context
        val (row, shown) = FixOptionsPage.makeValueRow(context, title) { pickExempt(channels) }
        val label = row.findViewById<TextView>(Utils.getResId("settings_account_tag_label", "id"))
        val size = ThemeUi.dp(context, 24)
        val picture = ownIcon(context, icon)
        picture?.setBounds(0, 0, size, size)
        label.setCompoundDrawablesRelative(picture, null, null, null)
        label.compoundDrawablePadding = ThemeUi.dp(context, 16)
        card.addView(row)
        return shown
    }

    private fun showExemptions() {
        roleCount?.text = countOf(existingRoles().size)
        channelCount?.text = countOf(rule.exemptChannels.size)
    }

    /** Without the deleted ones, which Discord keeps in the rule. */
    private fun existingRoles(): Set<Long> {
        val all = targets.roles()
        return if (all.isEmpty()) rule.exemptRoles else rule.exemptRoles.filterTo(LinkedHashSet()) { all.containsKey(it) }
    }

    private fun pickExempt(channels: Boolean) {
        val chosen = if (channels) rule.exemptChannels else rule.exemptRoles
        Utils.openPageWithProxy(
            linearLayout.context,
            TargetPickerPage(
                guildId,
                if (channels) "Allowed channels" else "Allowed roles",
                channels,
                if (channels) LinkedHashSet(chosen) else existingRoles(),
                if (channels) AutoModRule.MOST_CHANNELS else AutoModRule.MOST_ROLES,
                forAlerts = false,
            ) { picked ->
                chosen.clear()
                chosen.addAll(picked)
                showExemptions()
            },
        )
    }

    // endregion

    // region saving

    private fun addDelete(context: Context) {
        val button = UpdaterUi.button(context, "Delete Rule", UpdaterUi.Kind.RED) { askToDelete() }
        val side = ThemeUi.dp(context, 12)
        addView(button)
        button.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ThemeUi.dp(context, 44))
            .apply { setMargins(side, ThemeUi.dp(context, 8), side, ThemeUi.dp(context, 8)) }
    }

    private fun save() {
        readName()
        rule.problem()?.let { return Utils.showToast(it) }
        val body = rule.toJson().put("exempt_roles", JSONArray(existingRoles().map { it.toString() }))
        send(if (isNew) path() else "${path()}/${rule.id}", if (isNew) "POST" else "PATCH", body) { response ->
            onDone(AutoModRule.read(JSONObject(response)))
            Utils.showToast(if (isNew) "Rule created" else "Rule saved")
        }
    }

    private fun askToDelete() = confirm("Delete this rule?", "\"${rule.name}\" will be gone for good.") {
        send("${path()}/${rule.id}", "DELETE", JSONObject()) {
            onDone(null)
            Utils.showToast("Rule deleted")
        }
    }

    private fun askToDiscard() {
        val context = linearLayout.context
        confirm("Discard unsaved changes?", "You have unsaved changes, are you sure you want to discard them?") {
            ChannelListParts.activityOf(context)?.finish()
        }
    }

    /** Closes the page once it worked. */
    private fun send(path: String, method: String, body: JSONObject, worked: (String) -> Unit) {
        if (sending) return
        sending = true
        save?.isEnabled = false
        val context = linearLayout.context
        CaptchaRequests.send({ ChannelListParts.activityOf(context) }, logger, path, method, body) { response, problem ->
            sending = false
            save?.isEnabled = true
            if (response == null) {
                Utils.showToast(problem ?: "Something went wrong", true)
            } else {
                worked(response)
                if (open) ChannelListParts.activityOf(context)?.finish()
            }
        }
    }

    // endregion

    private fun path() = "/guilds/$guildId/auto-moderation/rules"

    private fun fragments() = ChannelListParts.activityOf(linearLayout.context)?.supportFragmentManager

    private fun ownIcon(context: Context, name: String) =
        PickRow.ownIcon(own, name, ThemeUi.color(context, "colorHeaderPrimary", Color.WHITE))

    private fun switch(context: Context, title: String, about: String?, on: Boolean): CheckedSetting =
        Utils.createCheckedSetting(context, CheckedSetting.ViewType.SWITCH, title, about).apply { isChecked = on }

    private fun confirm(title: String, about: String, then: () -> Unit) {
        val manager = fragments() ?: return
        val dialog = ConfirmDialog()
        dialog.setTitle(title)
            .setDescription(about)
            .setIsDangerous(true)
            .setOnOkListener {
                dialog.dismiss()
                then()
            }
            .show(manager, "AutoModConfirm")
    }

    /** Asks for a text, and closes once [take] accepts it. */
    private fun ask(title: String, about: String, value: String, type: Int, longest: Int, take: (String) -> Boolean) {
        val manager = fragments() ?: return
        val dialog = InputDialog()
        dialog.setTitle(title)
            .setDescription(about)
            .setPlaceholderText(title)
            .setInputType(type)
            .setOnOkListener { if (take(dialog.input)) dialog.dismiss() }
        dialog.setOnDialogShownListener {
            dialog.inputLayout.editText?.apply {
                filters = arrayOf<InputFilter>(InputFilter.LengthFilter(longest))
                if (type and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0) setSingleLine(false)
                setText(value)
                setSelection(text.length)
            }
        }
        dialog.show(manager, "AutoModInput")
    }

    private companion object {
        const val ADMINISTRATOR = 1L shl 3
        const val TIME_OUT = 1L shl 40

        /** Discord's word lists, in the web client's order, and what 126.21 calls their texts. */
        val LISTS = listOf(1 to "profanity", 3 to "slurs", 2 to "sexual_content")

        /** The web client's choices. */
        val TIMES = listOf(
            60 to "1 minute",
            300 to "5 minutes",
            600 to "10 minutes",
            3600 to "1 hour",
            86400 to "1 day",
            604800 to "1 week",
        )
    }
}
