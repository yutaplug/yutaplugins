package com.github.yutaplug.fixes.signin

import android.content.Context
import android.view.View
import com.aliucord.patcher.Hook
import com.discord.widgets.auth.WidgetAuthLanding
import com.github.yutaplug.fixes.Fix

/**
 * Logging in without getting logged out: a QR login, which gives Aliucord a token of its own ([QrLoginSheet]), and a
 * question before a pasted token is used ([TokenWarning]). The other side of a QR login, approving one for a computer
 * from Aliucord, is `qrlogin/`.
 */
internal class SafeLoginFix :
    Fix(
        "SafeLogin",
        "Safe login",
        "Discord now cancels a token when another app than the one it was made for uses it, which can log you out on " +
            "all your devices. This warns you before you log in with a token, and adds \"Log in with QR code\" to the " +
            "login screen: scan it with the official Discord app, or open it in the one on this phone, and approve " +
            "the login there.",
    ) {
    private val buttonId by lazy { View.generateViewId() }

    override fun start(context: Context) {
        TokenWarning(logger).patch(patcher)
        patcher.patch(
            WidgetAuthLanding::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook { call ->
                val screen = call.thisObject as WidgetAuthLanding
                LandingButton.add(call.args[0] as View, buttonId, "Log in with QR code") {
                    QrLoginSheet.show(screen.parentFragmentManager)
                }
            },
        )
    }

    override fun stop(context: Context) {}
}
