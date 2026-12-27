package com.github.yutaplug.fixes.addfriend

import android.content.res.ColorStateList
import android.text.InputFilter
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Logger
import com.aliucord.Utils
import com.discord.app.AppFragment
import com.discord.databinding.WidgetFriendsAddByIdBinding
import com.discord.utilities.intent.IntentUtils
import com.discord.utilities.rest.RestAPIAbortMessages
import com.discord.utilities.view.extensions.ViewExtensions
import com.discord.widgets.friends.WidgetFriendsAddById
import com.github.yutaplug.fixes.CaptchaRequests
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.copytoast.CopiedMessage
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputLayout
import com.lytefast.flexinput.R

/**
 * One open Add Friend page: Discord's own, with the parts it lacks added as copies of the ones it has. It sends the
 * request itself, since 126.21's can't have a note, needs a tag, and can't answer the captchas Discord asks for now.
 * Only the page's own views hold it.
 */
internal class AddFriendPage(private val screen: WidgetFriendsAddById, private val logger: Logger) {
    private val views: WidgetFriendsAddByIdBinding = WidgetFriendsAddById.`access$getBinding$p`(screen)
    private val context = screen.requireContext()
    private val username = views.e
    private val sendButton = views.d
    private lateinit var note: TextInputLayout
    private var sending = false

    fun setUp() {
        val spare = Spare()
        replaceTexts()
        addNote(spare.input)
        addLinkButtons(spare)
        // Room to scroll the last buttons away from the edge of the screen.
        views.c.setPadding(views.c.paddingLeft, dp(16), views.c.paddingRight, dp(16))

        sendButton.setOnClickListener { send() }
        views.c.setOnClickListener { hideKeyboard() }
        username.editText?.apply {
            // The keyboard's button goes on to the note, which has the one that sends.
            imeOptions = EditorInfo.IME_ACTION_NEXT
            setOnEditorActionListener(null)
        }
    }

    /** A second copy of Discord's layout, to take its parts from. */
    private inner class Spare {
        private val root = LayoutInflater.from(context)
            .inflate(ThemeUi.resourceId("widget_friends_add_by_id", "layout"), null) as ViewGroup

        val input: TextInputLayout get() = take("friends_add_text_edit_wrap")
        val label: TextView get() = take("friend_add_username_indicator")
        val button: MaterialButton get() = take("friends_add_send")

        private fun <T : View> take(name: String): T {
            val view = root.findViewById<T>(ThemeUi.resourceId(name, "id"))
            (view.parent as ViewGroup).removeView(view)
            // Discord finds its own parts by these ids.
            view.id = View.NO_ID
            return view
        }
    }

    private fun replaceTexts() {
        username.hint = "Enter a username"
        val old = context.getString(ThemeUi.resourceId("add_by_id_body", "string"))
        var place = 0
        while (place < views.c.childCount) {
            val text = views.c.getChildAt(place++) as? TextView ?: continue
            if (text.text.toString() == old) text.text = "You can add friends with their Discord username."
        }
    }

    private fun addNote(input: TextInputLayout) {
        note = input
        input.hint = "Add a note (optional)"
        input.isCounterEnabled = true
        input.counterMaxLength = NOTE_LENGTH
        input.setCounterTextAppearance(R.i.UiKit_TextAppearance_MaterialEditText_Label)
        input.counterTextColor = ColorStateList.valueOf(ThemeUi.color(context, "colorHeaderSecondary", 0xFFB9BBBE.toInt()))
        input.editText?.apply {
            filters = arrayOf<InputFilter>(InputFilter.LengthFilter(NOTE_LENGTH))
            imeOptions = EditorInfo.IME_ACTION_DONE
            setOnEditorActionListener { _, action, _ ->
                if (action != EditorInfo.IME_ACTION_DONE) return@setOnEditorActionListener false
                send()
                true
            }
        }
        val holder = username.parent as LinearLayout
        holder.addView(
            input,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(8) },
        )
    }

    private fun addLinkButtons(spare: Spare) {
        val label = spare.label
        label.text = "Send Link to Add Friends"
        (label.layoutParams as LinearLayout.LayoutParams).topMargin = dp(32)
        views.c.addView(label)

        val share = spare.button
        val copy = Spare().button
        val row = LinearLayout(context)
        for ((button, name) in arrayOf(share to "share_link", copy to "copy_link")) {
            button.setText(ThemeUi.resourceId(name, "string"))
            button.backgroundTintList =
                ColorStateList.valueOf(ThemeUi.color(context, "colorButtonSecondary", 0xFF4F545C.toInt()))
            button.isEnabled = true
            row.addView(
                button,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { if (button === copy) marginStart = dp(8) },
            )
        }
        views.c.addView(
            row,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(4) },
        )

        fun withLink(use: (String) -> Unit) {
            share.isEnabled = false
            copy.isEnabled = false
            FriendLink.get({ screen.activity }, logger) { link, error ->
                if (screen.view == null) return@get
                share.isEnabled = true
                copy.isEnabled = true
                if (link != null) use(link) else Utils.showToast(error ?: "Couldn't get your friend link.", true)
            }
        }
        share.setOnClickListener { withLink { IntentUtils.performChooserSendIntent(context, it) } }
        copy.setOnClickListener {
            withLink {
                Utils.setClipboard("Friend link", it)
                CopiedMessage.show("Copied your friend link")
            }
        }
    }

    private fun send() {
        if (sending) return
        val target = FriendTarget.of(ViewExtensions.getTextOrEmpty(username)) ?: return
        val body = target.request(ViewExtensions.getTextOrEmpty(note).trim())
        hideKeyboard()
        showError(null)
        sending = true
        sendButton.isEnabled = false
        CaptchaRequests.send(
            { screen.activity },
            logger,
            "/users/@me/relationships",
            "POST",
            body,
            location = "Search - Add Friend Search",
            explainCode = { code -> explain(code, target.shown) },
        ) { response, error ->
            sending = false
            if (screen.view == null) return@send
            if (response == null) {
                sendButton.isEnabled = ViewExtensions.getTextOrEmpty(username).isNotEmpty()
                showError(error ?: "Something went wrong.")
                return@send
            }
            Utils.showToast(context.getString(ThemeUi.resourceId("toast_add_friend", "string")))
            username.editText?.setText("")
            note.editText?.setText("")
        }
    }

    /** Discord's text for a refused request, or null to show what Discord answered. */
    private fun explain(code: Int, name: String): String? = when (RestAPIAbortMessages.getAbortCodeMessageResId(code)) {
        null -> null
        // It says to check the capitals, spaces and numbers, which usernames no longer have.
        ThemeUi.resourceId("add_friend_error_other", "string") ->
            "Hm, didn't work. Double check that the username is correct."
        else -> RestAPIAbortMessages.ResponseResolver.INSTANCE.getRelationshipResponse(context, code, name)?.toString()
    }

    private fun showError(text: String?) {
        if (text != null) username.setErrorTextAppearance(R.i.TextAppearance_Error)
        WidgetFriendsAddById.`access$setInputEditError`(screen, text)
    }

    private fun hideKeyboard() {
        AppFragment.`hideKeyboard$default`(screen, null, 1, null)
        note.clearFocus()
    }

    private fun dp(value: Int) = ThemeUi.dp(context, value)

    private companion object {
        /** The most characters Discord takes. */
        const val NOTE_LENGTH = 120
    }
}
