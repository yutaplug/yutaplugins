package com.github.yutaplug.fixes.qrlogin

import android.content.Context
import android.text.InputType
import android.view.View
import android.widget.CompoundButton
import android.widget.ViewFlipper
import com.aliucord.Http
import com.aliucord.Utils
import com.aliucord.fragments.InputDialog
import com.aliucord.patcher.Hook
import com.aliucord.utils.IOUtils
import com.discord.widgets.auth.WidgetRemoteAuth
import com.discord.widgets.auth.WidgetRemoteAuthViewModel
import com.github.yutaplug.fixes.Fix
import org.json.JSONObject

/**
 * Logging in on a computer by scanning its QR code. 126.21's Log in button sends `remote-auth/finish` without
 * handling Discord's security check, so it fails for accounts that have one: Discord answers 401 with an MFA
 * ticket (error 60003). This sends the request itself and, when asked, takes the authentication code, a backup
 * code, an SMS code or the password, verifies it with `/mfa/finish` and retries with the resulting token.
 *
 * It keeps "Keep me signed in" (126.21's `temporary`), and ends on 126.21's own "You're in!" screen.
 * WidgetRemoteAuth reloads when you come back from your authenticator app and then shows "not found"; while a
 * login is going on that's ignored, and the code prompt (a dialog) stays open over it.
 */
internal class QrLoginFix :
    Fix(
        "QRCodeLogin",
        "QR code login",
        "Fixes logging in on a computer by scanning its QR code when your account has 2FA or asks for your password.",
    ) {
    /** A login that has been confirmed and is waiting for its security check. */
    private class Login(val screen: WidgetRemoteAuth, val handshake: String, val temporary: Boolean) {
        var ticket = ""
        var method = ""
        var methods: List<String> = emptyList()
    }

    @Volatile private var current: Login? = null

    override fun start(context: Context) {
        patcher.patch(
            WidgetRemoteAuth::class.java,
            "configureUI",
            arrayOf(WidgetRemoteAuthViewModel.ViewState::class.java),
            Hook { call ->
                val screen = call.thisObject as WidgetRemoteAuth
                when (val state = call.args[0]) {
                    is WidgetRemoteAuthViewModel.ViewState.Loaded -> if (state.loginAllowed) takeOverLogin(screen, state.handshakeToken)
                    // The reload after switching apps; the login going on still uses its own handshake.
                    is WidgetRemoteAuthViewModel.ViewState.Failed -> current?.takeIf { it.screen === screen }?.let { showPending(screen) }
                }
            },
        )
    }

    override fun stop(context: Context) {
        patcher.unpatchAll()
        current = null
    }

    private fun takeOverLogin(screen: WidgetRemoteAuth, handshake: String) {
        val root = screen.view ?: return
        val confirmButton = root.find<View>("remote_auth_login_button") ?: return
        confirmButton.setOnClickListener {
            // The switch reads "Keep me signed in"; off means a temporary login.
            val keep = root.find<CompoundButton>("remote_auth_temporary_switch")?.isChecked ?: true
            confirmButton.isEnabled = false
            val login = Login(screen, handshake, !keep)
            current = login
            Utils.threadPool.execute { finish(login, null) }
        }
    }

    /** `remote-auth/finish`, with [mfaToken] once the security check passed. */
    private fun finish(login: Login, mfaToken: String?) {
        val result = post(
            "/users/@me/remote-auth/finish",
            JSONObject().put("handshake_token", login.handshake).put("temporary", login.temporary),
            mfaToken,
        )
        when {
            result.ok -> Utils.mainThread.post { succeeded(login) }
            result.json.optInt("code") == MFA_REQUIRED && mfaToken == null -> {
                val mfa = result.json.optJSONObject("mfa")
                login.ticket = mfa?.optString("ticket") ?: ""
                val methods = ArrayList<String>()
                mfa?.optJSONArray("methods")?.let { array ->
                    for (i in 0 until array.length()) array.optJSONObject(i)?.optString("type")?.let { methods.add(it) }
                }
                login.methods = methods
                login.method = METHOD_ORDER.firstOrNull { it in methods } ?: ""
                if (login.ticket.isEmpty() || login.method.isEmpty()) {
                    fail(login, "This account's security check isn't supported here (${methods.joinToString()}).")
                } else {
                    if (login.method == "sms") post("/mfa/sms/send", JSONObject().put("ticket", login.ticket), null)
                    Utils.mainThread.post { askCode(login, null) }
                }
            }
            else -> fail(login, result.message("Couldn't log in"))
        }
    }

    private fun askCode(login: Login, error: String?) {
        val screen = login.screen
        if (!screen.isAdded) return
        val password = login.method == "password"
        val dialog = InputDialog()
            .setTitle(if (password) "Password required" else "Two-factor authentication")
            .setDescription(
                (error?.let { "$it\n\n" } ?: "") + when (login.method) {
                    "password" -> "Enter your password to log in on the computer."
                    "sms" -> "Enter the code sent to your phone."
                    else -> "Enter the 6-digit code from your authenticator app" +
                        (if ("backup" in login.methods) ", or a backup code." else ".")
                },
            )
            .setPlaceholderText(if (password) "Password" else "Code")
            .setInputType(
                if (password) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_CLASS_TEXT,
            )
        dialog.setCancelable(false)
        dialog.setOnOkListener {
            // Never trim a password; codes may have spaces or dashes typed in.
            val input = if (password) dialog.input else dialog.input.trim().replace(" ", "")
            if (input.isEmpty()) return@setOnOkListener
            dialog.dismiss()
            Utils.threadPool.execute { verify(login, input) }
        }
        dialog.setOnCancelListener {
            dialog.dismiss()
            cancel(login)
        }
        dialog.show(screen.parentFragmentManager, "QrLoginCode")
    }

    private fun verify(login: Login, input: String) {
        // A backup code is 8 characters, often typed with a dash; an app code is 6 digits.
        val type = if (login.method == "totp" && "backup" in login.methods && (input.length == 8 || '-' in input)) "backup" else login.method
        val result = post("/mfa/finish", JSONObject().put("ticket", login.ticket).put("mfa_type", type).put("data", input), null)
        val token = result.json.optString("token")
        if (!result.ok || token.isEmpty()) {
            val message = if (result.json.optInt("code") == INVALID_CODE) "That code isn't right." else result.message("Couldn't check the code")
            Utils.mainThread.post { askCode(login, message) }
            return
        }
        finish(login, token)
    }

    private fun succeeded(login: Login) {
        current = null
        val root = login.screen.view ?: return
        // 126.21's own success screen.
        root.find<ViewFlipper>("remote_auth_view_flipper")?.displayedChild = SUCCESS_SCREEN
        root.find<View>("remote_auth_finish_button")?.setOnClickListener { login.screen.activity?.finish() }
    }

    private fun showPending(screen: WidgetRemoteAuth) {
        screen.view?.find<ViewFlipper>("remote_auth_view_flipper")?.displayedChild = PENDING_SCREEN
    }

    private fun fail(login: Login, message: String) {
        current = null
        Utils.mainThread.post {
            Utils.showToast(message, true)
            login.screen.view?.find<View>("remote_auth_login_button")?.isEnabled = true
        }
    }

    private fun cancel(login: Login) {
        current = null
        Utils.threadPool.execute { post("/users/@me/remote-auth/cancel", JSONObject().put("handshake_token", login.handshake), null) }
        login.screen.activity?.finish()
    }

    private class Result(val status: Int, val json: JSONObject) {
        val ok get() = status / 100 == 2

        fun message(fallback: String): String = json.optString("message").ifEmpty { "$fallback ($status)" }
    }

    private fun post(route: String, body: JSONObject, mfaToken: String?): Result {
        return try {
            val request = Http.Request.newDiscordRequest(route, "POST")
            try {
                request.setRequestTimeout(15_000)
                request.setHeader("Content-Type", "application/json")
                if (mfaToken != null) {
                    request.setHeader("X-Discord-MFA-Authorization", mfaToken)
                    request.setHeader("Cookie", "__Secure-recent_mfa=$mfaToken")
                }
                request.executeWithBody(body.toString())
                val status = request.conn.responseCode
                val stream = if (status / 100 == 2) request.conn.inputStream else request.conn.errorStream
                val text = stream?.let { IOUtils.readAsText(it) } ?: ""
                val json = try {
                    if (text.trim().isEmpty()) JSONObject() else JSONObject(text)
                } catch (_: Exception) {
                    JSONObject()
                }
                Result(status, json)
            } finally {
                request.close()
            }
        } catch (error: Throwable) {
            logger.error("Discord refused $route", error)
            Result(0, JSONObject().put("message", "Couldn't reach Discord"))
        }
    }

    private fun <T : View> View.find(name: String): T? = findViewById(Utils.getResId(name, "id"))

    private companion object {
        const val MFA_REQUIRED = 60003
        const val INVALID_CODE = 60008

        /** The view flipper's children in `widget_remote_auth`. */
        const val PENDING_SCREEN = 0
        const val SUCCESS_SCREEN = 3

        /** Which check to ask for when several are allowed. */
        val METHOD_ORDER = listOf("totp", "sms", "backup", "password")
    }
}
