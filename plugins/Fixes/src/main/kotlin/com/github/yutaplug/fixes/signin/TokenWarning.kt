package com.github.yutaplug.fixes.signin

import android.view.View
import com.aliucord.Logger
import com.aliucord.fragments.ConfirmDialog
import com.aliucord.patcher.PreHook
import com.discord.app.AppFragment
import com.github.yutaplug.fixes.FixPatcher
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

/**
 * Asks before Aliucord's "Login using token" page sends the token anywhere. Since December 2026 Discord revokes a
 * token that's used by another kind of app than the one it was made for, and even the page's own check of the token
 * counts as using it.
 */
internal class TokenWarning(private val logger: Logger) {
    /** Set while a token the user confirmed goes through. Main thread only. */
    private var confirmed = false

    fun patch(patcher: FixPatcher) {
        val login = try {
            // By name: it's a part of Aliucord that may be renamed or removed.
            Class.forName("com.aliucord.coreplugins.TokenLogin\$Page").getDeclaredMethod("login", CharSequence::class.java)
        } catch (e: Throwable) {
            logger.warn("Aliucord's token page isn't there, so there's nothing to warn about: $e")
            return
        }
        patcher.patch(
            login,
            PreHook { call ->
                if (confirmed) return@PreHook
                val page = call.thisObject as? AppFragment ?: return@PreHook
                val token = call.args[0]?.toString() ?: return@PreHook
                // The page has its own message for an empty one.
                if (token.trim().isEmpty()) return@PreHook
                call.result = null
                ask(page) { send(login, page, token) }
            },
        )
    }

    private fun ask(page: AppFragment, send: () -> Unit) {
        val manager = page.parentFragmentManager
        if (manager.findFragmentByTag(TAG) != null) return
        val dialog = TokenWarningDialog()
        dialog.setTitle("This can log you out everywhere")
            .setDescription(
                "Discord now cancels a token that's used in another app than the one it was made for, like one copied " +
                    "from a browser or the PC app. That can log you out on all your devices.\n\n" +
                    "Log in normally or with a QR code instead: both give Aliucord a token of its own. Only continue if " +
                    "this token was made by Aliucord.",
            )
            .setIsDangerous(true)
            .setOnOkListener {
                dialog.dismiss()
                send()
            }
            .setOnCancelListener {
                dialog.dismiss()
                page.activity?.onBackPressed()
            }
        dialog.show(manager, TAG)
    }

    private fun send(login: Method, page: AppFragment, token: String) {
        confirmed = true
        try {
            login.invoke(page, token)
        } catch (e: InvocationTargetException) {
            // Only the kind of error: its message could have the token in it.
            logger.warn("The token page failed: ${e.targetException.javaClass.name}")
        } finally {
            confirmed = false
        }
    }

    private companion object {
        const val TAG = "FixesTokenWarning"
    }
}

/** A class of its own, since Android can't show an anonymous one. */
internal class TokenWarningDialog : ConfirmDialog() {
    override fun onViewBound(view: View) {
        super.onViewBound(view)
        okButton.setText("Use the token")
        cancelButton.setText("Go back")
    }
}
