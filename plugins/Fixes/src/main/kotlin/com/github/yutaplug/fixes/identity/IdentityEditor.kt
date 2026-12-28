package com.github.yutaplug.fixes.identity

import android.text.Editable
import android.text.InputFilter
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Http
import com.aliucord.Utils
import com.aliucord.fragments.ConfirmDialog
import com.discord.stores.StoreStream
import com.discord.widgets.settings.profile.SettingsUserProfileViewModel
import com.discord.widgets.settings.profile.WidgetEditUserOrGuildMemberProfile
import com.github.yutaplug.fixes.CaptchaRequests
import com.google.android.material.textfield.TextInputLayout
import org.json.JSONObject

/**
 * The Display Name and Pronouns fields of one Edit Profile screen: sections copied from the screen's own Nickname
 * section, what they held when loaded, and saving them (before Discord saves its own changes, if there are any).
 * In a server profile there's only Pronouns, the server's own pronouns; the server nickname is Discord's.
 */
internal class IdentityEditor(private val fix: DisplayNamePronounsFix, private val screen: WidgetEditUserOrGuildMemberProfile) {
    /** A text field and the value Discord has for it. */
    private inner class Field(val input: TextInputLayout, var saved: String) {
        val text: String get() = input.editText?.text?.toString()?.trim().orEmpty()
        val changed: Boolean get() = input.isEnabled && text != saved
    }

    private var displayName: Field? = null
    private var pronouns: Field? = null
    private var guildId: Long? = null
    private var state: SettingsUserProfileViewModel.ViewState.Loaded? = null
    private var saving = false

    /** Set once leaving without saving was confirmed, so the next back press isn't stopped again. */
    var leaving = false

    val changed: Boolean get() = displayName?.changed == true || pronouns?.changed == true

    /** Each new state of the screen (it redraws its own parts, the Save button included). */
    fun onState(loaded: SettingsUserProfileViewModel.ViewState.Loaded) {
        state = loaded
        if (pronouns == null) build(loaded)
        updateSaveButton()
    }

    private fun build(loaded: SettingsUserProfileViewModel.ViewState.Loaded) {
        val root = screen.view ?: return
        val list = root.findViewById<LinearLayout>(Utils.getResId("profile_container", "id")) ?: return
        val nick = root.findViewById<View>(Utils.getResId("nick_container", "id")) ?: return
        guildId = loaded.guild?.id
        var at = list.indexOfChild(nick) + 1
        if (guildId == null) {
            val name = section("Display Name", NAME_LIMIT, loaded.user.username)
            name.first.tag = NAME_TAG
            list.addView(name.first, at++)
            // The display name style goes between the two, and may be there already.
            if (list.getChildAt(at)?.tag == STYLE_TAG) at++
            displayName = Field(name.second, currentDisplayName()).also { it.input.editText?.setText(it.saved) }
        }
        val words = section("Pronouns", PRONOUNS_LIMIT, "Add your pronouns")
        list.addView(words.first, at)
        val field = Field(words.second, "")
        pronouns = field
        // Usable once Discord says what they are now, so an untouched field never clears them.
        field.input.isEnabled = false
        loadPronouns(loaded.user.id) { value ->
            field.saved = value ?: ""
            field.input.editText?.setText(field.saved)
            field.input.isEnabled = true
            if (value == null) Utils.showToast("Couldn't load your pronouns")
            updateSaveButton()
        }
    }

    /** A copy of the screen's Nickname section (header, card, text box) with its own ids. */
    private fun section(title: String, limit: Int, placeholder: String): Pair<View, TextInputLayout> {
        val context = screen.requireContext()
        val copy = LayoutInflater.from(context).inflate(Utils.getResId("widget_settings_user_profile", "layout"), null, false)
        val section = copy.findViewById<ViewGroup>(Utils.getResId("nick_container", "id"))
        (section.parent as ViewGroup).removeView(section)
        section.id = View.generateViewId()
        section.visibility = View.VISIBLE
        section.findViewById<TextView>(Utils.getResId("nickname_header", "id"))?.let {
            it.id = View.generateViewId()
            it.text = title
        }
        section.findViewById<View>(Utils.getResId("nickname_editor_card", "id"))?.id = View.generateViewId()
        val input = section.findViewById<TextInputLayout>(Utils.getResId("set_nickname_text", "id"))
        input.id = View.generateViewId()
        input.hint = title
        input.placeholderText = placeholder
        input.isCounterEnabled = true
        input.counterMaxLength = limit
        val edit = input.editText
        edit?.id = View.generateViewId()
        edit?.filters = arrayOf(InputFilter.LengthFilter(limit))
        // The section's clear button, as on the nickname.
        input.setEndIconOnClickListener { edit?.setText("") }
        edit?.addTextChangedListener(
            object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

                override fun afterTextChanged(s: Editable?) {
                    input.setEndIconVisible(s != null && s.isNotEmpty())
                    updateSaveButton()
                }
            },
        )
        return section to input
    }

    /** Your display name; added to the user class by Aliucord's installer, so read by reflection. */
    private fun currentDisplayName(): String {
        val me = StoreStream.getUsers().me ?: return ""
        return try {
            me.javaClass.getMethod("getGlobalName").invoke(me) as String? ?: ""
        } catch (_: Throwable) {
            ""
        }
    }

    /** Your pronouns (in the screen's server, for a server profile) from your profile; null if they can't be read. */
    private fun loadPronouns(userId: Long, then: (String?) -> Unit) {
        val server = guildId
        Utils.threadPool.execute {
            val value = try {
                val query = "with_mutual_guilds=false" + (server?.let { "&guild_id=$it" } ?: "")
                val profile = Http.Request.newDiscordRNRequest("/users/$userId/profile?$query", "GET").use { request ->
                    JSONObject(request.setRequestTimeout(20_000).execute().text())
                }
                val part = if (server != null) profile.optJSONObject("guild_member_profile") else profile.optJSONObject("user_profile")
                part?.optString("pronouns").orEmpty()
            } catch (e: Throwable) {
                fix.logger.warn("Could not load pronouns: ${e.message}")
                null
            }
            Utils.mainThread.post { if (screen.isAdded) then(value) }
        }
    }

    /** Shown while there's something to save, Discord's changes or these fields'. */
    private fun updateSaveButton() {
        val button = saveButton() ?: return
        button.visibility = if (changed || state?.showSaveFab == true) View.VISIBLE else View.GONE
    }

    private fun saveButton(): View? = screen.view?.findViewById(Utils.getResId("save_fab", "id"))

    /** The Save button: these fields first (they may need a captcha), then Discord's own changes. */
    fun save() {
        if (saving) return
        if (!changed) {
            saveDiscordChanges()
            return
        }
        val error = problem()
        if (error != null) {
            showError(error)
            return
        }
        val body = JSONObject()
        displayName?.takeIf { it.changed }?.let { body.put("global_name", it.text.takeIf { name -> name.isNotEmpty() } ?: JSONObject.NULL) }
        pronouns?.takeIf { it.changed }?.let { body.put("pronouns", it.text) }
        val path = guildId?.let { "/guilds/$it/profile/@me" } ?: "/users/@me"
        saving = true
        saveButton()?.isEnabled = false
        CaptchaRequests.send({ screen.activity }, fix.logger, path, "PATCH", body) { _, failure ->
            saving = false
            saveButton()?.isEnabled = true
            if (failure != null) {
                showError(failure)
                return@send
            }
            val newName = displayName?.takeIf { it.changed }?.text
            // Server pronouns aren't the ones shown on your profile everywhere.
            val newPronouns = pronouns?.takeIf { it.changed && guildId == null }?.text
            displayName?.let { it.saved = it.text }
            pronouns?.let { it.saved = it.text }
            try {
                fix.showSaved(newName, newPronouns, state?.userProfile)
            } catch (e: Throwable) {
                fix.logger.error("Could not show the saved profile", e)
            }
            if (state?.showSaveFab == true) {
                saveDiscordChanges()
            } else {
                Utils.showToast("Profile saved")
                updateSaveButton()
            }
        }
    }

    private fun problem(): String? {
        val name = displayName?.takeIf { it.changed }?.text
        if (name != null && name.length > NAME_LIMIT) return "Display names can be at most $NAME_LIMIT characters."
        val words = pronouns?.takeIf { it.changed }?.text
        if (words != null && words.length > PRONOUNS_LIMIT) return "Pronouns can be at most $PRONOUNS_LIMIT characters."
        return null
    }

    /** What the Save button did before: Discord's own click handler for it. */
    private fun saveDiscordChanges() {
        val root = screen.view ?: return
        try {
            // A lambda class, so made by reflection.
            val listener = Class.forName("com.discord.widgets.settings.profile.WidgetEditUserOrGuildMemberProfile\$onViewBound\$1")
                .getConstructor(WidgetEditUserOrGuildMemberProfile::class.java, View::class.java)
                .newInstance(screen, root) as View.OnClickListener
            listener.onClick(saveButton())
        } catch (e: Throwable) {
            fix.logger.error("Could not save the rest of the profile", e)
        }
    }

    private fun showError(message: String) {
        if (!screen.isAdded) return
        val dialog = ConfirmDialog()
        dialog
            .setTitle("Couldn't save your profile")
            .setDescription(message)
            .setOnOkListener { dialog.dismiss() }
            .show(screen.parentFragmentManager, "FixesProfileError")
    }

    /** Asks before leaving with unsaved display name or pronouns; [leave] goes back for real. */
    fun confirmLeaving(leave: () -> Unit) {
        val dialog = ConfirmDialog()
        dialog
            .setTitle("Discard changes?")
            .setDescription("Your display name or pronouns changes haven't been saved.")
            .setIsDangerous(true)
            .setOnOkListener {
                dialog.dismiss()
                leaving = true
                leave()
            }.show(screen.parentFragmentManager, "FixesProfileDiscard")
    }

    companion object {
        /** Tags of the Display Name section, and of the Display Name Style row (from `profilepickers`) that goes under it. */
        const val NAME_TAG = "FixesDisplayName"
        const val STYLE_TAG = "FixesDisplayNameStyle"

        private const val NAME_LIMIT = 32
        private const val PRONOUNS_LIMIT = 40
    }
}
