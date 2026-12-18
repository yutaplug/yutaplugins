package com.github.yutaplug.fixes.accountchanges

import android.content.Context
import android.view.View
import android.view.inputmethod.EditorInfo
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.app.AppFragment
import com.discord.stores.StoreStream
import com.discord.utilities.view.extensions.ViewExtensions
import com.discord.utilities.view.validators.ValidationManager
import com.discord.widgets.user.WidgetUserPasswordVerify
import com.github.yutaplug.fixes.CaptchaRequests
import com.github.yutaplug.fixes.Fix
import org.json.JSONObject

/**
 * Changing the username (or email) goes through 126.21's password screen, which sends `PATCH /users/@me` and can't
 * show a captcha. When Discord wants one it refuses with a message telling you to update the app. For those changes
 * the screen's save button and the keyboard's Done send the same request through [CaptchaRequests], which solves the
 * captcha with Discord's own hCaptcha screen and sends it again. The phone number actions are left to Discord.
 */
internal class AccountChangesFix :
    Fix(
        "accountChanges",
        "Username changes",
        "Fixes changing your username or email failing with a message asking to update the app, by showing the captcha Discord asks for.",
    ) {
    override fun start(context: Context) {
        patcher.patch(
            WidgetUserPasswordVerify::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook { param ->
                val screen = param.thisObject as WidgetUserPasswordVerify
                val action = screen.mostRecentIntent.getSerializableExtra(EXTRA_ACTION)
                if (action != WidgetUserPasswordVerify.Companion.Action.UpdateAccountInfo) return@Hook
                val binding = WidgetUserPasswordVerify.`access$getBinding$p`(screen)
                binding.d.setOnClickListener { save(screen) }
                binding.c.editText?.setOnEditorActionListener { _, actionId, _ ->
                    if (actionId != EditorInfo.IME_ACTION_DONE) return@setOnEditorActionListener false
                    save(screen)
                    true
                }
            },
        )
    }

    override fun stop(context: Context) {}

    private fun save(screen: WidgetUserPasswordVerify) {
        try {
            val validation = WidgetUserPasswordVerify::class.java.getDeclaredMethod("getValidationManager")
                .apply { isAccessible = true }
                .invoke(screen) as ValidationManager
            if (!ValidationManager.`validate$default`(validation, false, 1, null)) return
        } catch (error: Throwable) {
            logger.error("Couldn't check the password field", error)
        }
        AppFragment.`hideKeyboard$default`(screen, null, 1, null)
        val binding = WidgetUserPasswordVerify.`access$getBinding$p`(screen)
        // Never trim passwords.
        val password = ViewExtensions.getTextOrEmpty(binding.c)
        val intent = screen.mostRecentIntent
        val body = JSONObject().put("password", password)
        intent.getStringExtra(EXTRA_USERNAME)?.let { body.put("username", it) }
        // No discriminator: tags are gone, and Discord refuses the "0000" 126.21 fills in (it must be 1 or more).
        intent.getStringExtra(EXTRA_EMAIL)?.let { body.put("email", it) }
        intent.getStringExtra(EXTRA_EMAIL_TOKEN)?.let { body.put("email_token", it) }
        binding.d.isEnabled = false
        binding.b.setDimmed(true, false)
        CaptchaRequests.send({ screen.activity }, logger, "/users/@me", "PATCH", body) { response, failure ->
            if (screen.view == null) return@send
            binding.d.isEnabled = true
            binding.b.setDimmed(false, false)
            if (failure != null) {
                Utils.showToast(failure, true)
                return@send
            }
            try {
                // Discord gives a new token with account changes; its own screen switches to it, then says Saved.
                val token = JSONObject(response ?: "{}").optString("token")
                if (token.isNotEmpty()) StoreStream.getAuthentication().setAuthed(token)
                WidgetUserPasswordVerify.`access$finishWithSuccess`(screen)
            } catch (error: Throwable) {
                logger.error("Couldn't finish the account change", error)
            }
        }
    }

    private companion object {
        const val EXTRA_ACTION = "INTENT_EXTRA_ACTION"
        const val EXTRA_USERNAME = "INTENT_EXTRA_USERNAME"
        const val EXTRA_EMAIL = "INTENT_EXTRA_EMAIL"
        const val EXTRA_EMAIL_TOKEN = "INTENT_EXTRA_EMAIL_TOKEN"
    }
}
