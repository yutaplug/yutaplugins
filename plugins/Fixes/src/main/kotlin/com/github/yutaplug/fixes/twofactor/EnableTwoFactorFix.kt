package com.github.yutaplug.fixes.twofactor

import android.content.Context
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import b.a.a.s
import com.aliucord.Http
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.utilities.view.extensions.ViewExtensions
import com.discord.views.CodeVerificationView
import com.discord.widgets.settings.account.mfa.WidgetEnableMFAInput
import com.discord.widgets.settings.account.mfa.WidgetEnableMFASteps
import com.discord.widgets.settings.account.mfa.WidgetEnableMFAViewModel
import com.github.yutaplug.fixes.Fix
import org.json.JSONObject
import java.lang.reflect.Field
import java.security.SecureRandom

/**
 * Turning on 2FA in Discord 126.21 sends `POST /users/@me/mfa/totp/enable` twice: first from the password dialog
 * (`b.a.a.s`, WidgetEnableTwoFactorPasswordDialog) with a made-up code and secret, to check the password (Discord
 * answers 60005 when it's right), then from the code screen with the real code and secret. Discord now answers both
 * with 401 and an MFA ticket (error 60003), shown as "You are unauthorized to perform this request", so the setup
 * stopped at the password. Both buttons get a listener of the fix's own, which sends the same request, confirms the
 * ticket through `/mfa/finish` with the password, and sends it again with the token Discord gives. Any other error
 * shows Discord's own message instead of the generic one. Discord also wants a 32-character secret now, so the
 * setup gets one made from 20 secure random bytes instead of 126.21's 16 characters.
 */
internal class EnableTwoFactorFix :
    Fix(
        "enableTwoFactor",
        "Turning on 2FA",
        "Fixes turning on two-factor authentication failing with \"You are unauthorized to perform this request\".",
    ) {
    private var secretField: Field? = null
    private var passwordField: Field? = null

    @Volatile private var running = false

    override fun start(context: Context) {
        val model = WidgetEnableMFAViewModel::class.java
        secretField = model.getDeclaredField("encodedTotpSecret").apply { isAccessible = true }
        passwordField = model.getDeclaredField("password").apply { isAccessible = true }
        running = true
        // The secret, once per setup: 126.21 makes 16 characters (10 bytes from a time-seeded Random), Discord now
        // wants 32. A saved one (the screen made again) is already the fix's.
        patcher.patch(
            WidgetEnableMFASteps::class.java.getDeclaredMethod("onViewStateRestored", Bundle::class.java),
            Hook { param ->
                val saved = (param.args[0] as Bundle?)?.getString("STATE_TOTP_SECRET_KEY")
                if (saved != null) return@Hook
                WidgetEnableMFASteps.`access$getViewModel$p`(param.thisObject as WidgetEnableMFASteps).setTotpSecret(newSecret())
            },
        )
        // The password dialog, once each time it's shown.
        patcher.patch(
            s::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook { param ->
                val dialog = param.thisObject as s
                val button = dialog.g().c
                button.setOnClickListener { onPasswordEntered(dialog) }
            },
        )
        // The code screen, once each time it's made.
        patcher.patch(
            WidgetEnableMFAInput::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook { param ->
                val screen = param.thisObject as WidgetEnableMFAInput
                val codeBox = findCodeBox(param.args[0] as View) ?: return@Hook logger.warn("No code box on the 2FA screen")
                codeBox.setOnCodeEntered { code ->
                    onCodeEntered(screen, codeBox, code)
                    kotlin.Unit.a
                }
            },
        )
    }

    override fun stop(context: Context) {
        running = false
        secretField = null
        passwordField = null
    }

    /** 20 random bytes in base32 (RFC 4648, no padding): 32 characters, lowercase like 126.21 shows its own. */
    private fun newSecret(): String {
        val bytes = ByteArray(20)
        SecureRandom().nextBytes(bytes)
        val alphabet = "abcdefghijklmnopqrstuvwxyz234567"
        val out = StringBuilder(32)
        var buffer = 0
        var bits = 0
        for (byte in bytes) {
            buffer = (buffer shl 8) or (byte.toInt() and 0xff)
            bits += 8
            while (bits >= 5) {
                bits -= 5
                out.append(alphabet[(buffer shr bits) and 31])
            }
        }
        return out.toString()
    }

    // region password dialog

    private fun onPasswordEntered(dialog: s) {
        val binding = dialog.g()
        // Never trim passwords.
        val password = ViewExtensions.getTextOrEmpty(binding.d)
        binding.c.setIsLoading(true)
        Utils.threadPool.execute {
            val error = try {
                // Only the password: Discord checks it and answers 60005 when it's right.
                val answer = send(JSONObject().put("password", password), password)
                if (answer.json.optInt("code") == PASSWORD_RIGHT) {
                    null
                } else {
                    logger.warn("2FA password check: HTTP ${answer.status}, code ${answer.json.optInt("code")}: ${explain(answer)}")
                    explain(answer)
                }
            } catch (e: Throwable) {
                logger.error("2FA password check failed", e)
                e.message ?: "Couldn't check your password."
            }
            Utils.mainThread.post {
                try {
                    if (dialog.view != null) dialog.g().c.setIsLoading(false)
                    if (error != null) return@post Utils.showToast(error, true)
                    dialog.dismiss()
                    // Discord's own next step (it saves the password in the view model). A Discord Function1: called
                    // by reflection, not through a Kotlin cast.
                    val next = dialog.m
                    next.javaClass.getMethod("invoke", Any::class.java).invoke(next, password)
                } catch (e: Throwable) {
                    logger.error("Couldn't go on from the 2FA password", e)
                }
            }
        }
    }

    // endregion

    // region code screen

    private fun findCodeBox(view: View): CodeVerificationView? {
        if (view is CodeVerificationView) return view
        if (view !is ViewGroup) return null
        var i = 0
        while (i < view.childCount) findCodeBox(view.getChildAt(i++))?.let { return it }
        return null
    }

    private fun onCodeEntered(screen: WidgetEnableMFAInput, codeBox: View, entered: String) {
        val viewModel = WidgetEnableMFAInput.`access$getViewModel$p`(screen)
        // Turned off while the screen was open: Discord's own way.
        if (!running) return viewModel.enableMFA(codeBox.context, entered)
        val secret = secretField?.get(viewModel) as String?
        val password = passwordField?.get(viewModel) as String?
        // Discord's own method does nothing without these either.
        if (secret == null || password == null) return
        viewModel.updateViewState(WidgetEnableMFAViewModel.ViewState(true, null))
        val code = entered.replace(" ", "")
        Utils.threadPool.execute { turnOn(viewModel, code, secret, password) }
    }

    private fun turnOn(viewModel: WidgetEnableMFAViewModel, code: String, secret: String, password: String) {
        val outcome = try {
            val answer = send(JSONObject().put("code", code).put("secret", secret).put("password", password), password)
            val token = answer.json.optString("token")
            if (answer.status / 100 == 2 && token.isNotEmpty()) {
                Outcome(token, null)
            } else {
                logger.warn("Turning on 2FA failed: HTTP ${answer.status}, code ${answer.json.optInt("code")}: ${explain(answer)}")
                Outcome(null, explain(answer))
            }
        } catch (error: Throwable) {
            logger.error("Turning on 2FA failed", error)
            Outcome(null, error.message ?: "Couldn't turn on two-factor authentication.")
        }
        Utils.mainThread.post {
            try {
                if (outcome.token != null) {
                    WidgetEnableMFAViewModel.`access$handleMFASuccess`(viewModel, outcome.token)
                } else {
                    Utils.showToast(outcome.error ?: "Couldn't turn on two-factor authentication.", true)
                    // Back to the code screen, like Discord does after a failure.
                    WidgetEnableMFAViewModel.`access$handleMFAFailure`(viewModel)
                }
            } catch (error: Throwable) {
                logger.error("Couldn't show the 2FA result", error)
            }
        }
    }

    private class Outcome(val token: String?, val error: String?)

    // endregion

    // region requests

    /** Sends [body] to the enable endpoint, confirming Discord's MFA ticket with [password] if it asks for one. */
    private fun send(body: JSONObject, password: String): Answer {
        val answer = post(ENABLE_PATH, body, null)
        if (answer.status != 401 || answer.json.optInt("code") != MFA_REQUIRED) return answer
        val token = confirmWithPassword(answer.json, password) ?: return answer
        return post(ENABLE_PATH, body, token)
    }

    /** Confirms the ticket in Discord's MFA answer with the password; the token for the retry, or null. */
    private fun confirmWithPassword(answer: JSONObject, password: String): String? {
        val mfa = answer.optJSONObject("mfa") ?: return null
        val ticket = mfa.optString("ticket")
        if (ticket.isEmpty()) return null
        val methods = mfa.optJSONArray("methods")
        var offered = false
        var i = 0
        while (methods != null && i < methods.length()) {
            if (methods.optJSONObject(i++)?.optString("type") == "password") offered = true
        }
        if (!offered) {
            logger.warn("Turning on 2FA: Discord didn't offer the password to confirm with")
            return null
        }
        val finish = post("/mfa/finish", JSONObject().put("ticket", ticket).put("mfa_type", "password").put("data", password), null)
        val token = finish.json.optString("token")
        if (finish.status / 100 == 2 && token.isNotEmpty()) return token
        logger.warn("Turning on 2FA: /mfa/finish answered HTTP ${finish.status}: ${explain(finish)}")
        throw IllegalStateException(explain(finish))
    }

    /** Discord's most specific message: a field's own error, else the general one. */
    private fun explain(answer: Answer): String {
        val errors = answer.json.optJSONObject("errors")
        val names = errors?.keys()
        while (names != null && names.hasNext()) {
            val message = errors.optJSONObject(names.next())?.optJSONArray("_errors")?.optJSONObject(0)?.optString("message")
            if (message != null && message.isNotEmpty()) return message
        }
        val message = answer.json.optString("message")
        return if (message.isNotEmpty()) message else "Couldn't turn on two-factor authentication (HTTP ${answer.status})."
    }

    private class Answer(val status: Int, val json: JSONObject)

    private fun post(path: String, body: JSONObject, mfaToken: String?): Answer {
        Http.Request.newDiscordRNRequest(path, "POST").use { request ->
            request.setRequestTimeout(20_000).setHeader("Content-Type", "application/json")
            if (mfaToken != null) {
                request.setHeader("X-Discord-MFA-Authorization", mfaToken)
                request.setHeader("Cookie", "__Secure-recent_mfa=$mfaToken")
            }
            request.executeWithBody(body.toString())
            val status = request.conn.responseCode
            val stream = if (status / 100 == 2) request.conn.inputStream else request.conn.errorStream
            val text = try {
                stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            } catch (_: Throwable) {
                ""
            }
            val json = try {
                if (text.trim().isEmpty()) JSONObject() else JSONObject(text)
            } catch (_: Throwable) {
                JSONObject()
            }
            return Answer(status, json)
        }
    }

    // endregion

    private companion object {
        const val ENABLE_PATH = "/users/@me/mfa/totp/enable"
        const val MFA_REQUIRED = 60003

        /** Discord's answer to a password-only request when the password is right. */
        const val PASSWORD_RIGHT = 60005
    }
}
