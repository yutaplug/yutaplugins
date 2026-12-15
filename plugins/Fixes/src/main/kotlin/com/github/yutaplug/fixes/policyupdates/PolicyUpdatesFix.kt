package com.github.yutaplug.fixes.policyupdates

import android.content.Context
import android.view.View
import com.aliucord.Http
import com.aliucord.Utils
import com.aliucord.patcher.PreHook
import com.discord.app.AppActivity
import com.discord.models.requiredaction.RequiredAction
import com.discord.stores.StoreStream
import com.discord.stores.StoreUserRequiredActions
import com.discord.widgets.tos.WidgetTos
import com.github.yutaplug.fixes.Fix
import de.robv.android.xposed.XC_MethodHook

/**
 * Discord's screen about updated terms and policies. Its "Got it" button sends your answer and closes the screen at
 * once, but the request is tied to the screen, so closing it cancels the request. Discord still has the answer down as
 * missing, and the screen behind opens it again, until one request happens to get through before it's cancelled.
 *
 * Here the answer is sent on its own, and the app stops asking before the screen closes, so nothing reopens it. If the
 * request fails, Discord asks again the next time the app connects.
 */
internal class PolicyUpdatesFix :
    Fix(
        "PolicyUpdatesFix",
        "Policy updates screen",
        "Fixes the screen about Discord's updated terms and policies coming back each time you tap Got it: one tap " +
            "closes it for good.",
    ) {
    private val pendingAction by lazy {
        StoreUserRequiredActions::class.java.getDeclaredField("userRequiredAction").apply { isAccessible = true }
    }

    override fun start(context: Context) {
        // The button's listener for policies already in effect, and the one for changes announced ahead.
        answerFrom("com.discord.widgets.tos.WidgetTos\$configureAgreementUI\$\$inlined\$with\$lambda\$1")
        answerFrom("com.discord.widgets.tos.WidgetTos\$configureCommonTosModalUI\$1")
    }

    override fun stop(context: Context) {}

    private fun answerFrom(listenerName: String) {
        val listener = Class.forName(listenerName)
        val screenField = listener.getDeclaredField("this\$0").apply { isAccessible = true }
        patcher.patch(
            listener.getDeclaredMethod("onClick", View::class.java),
            PreHook { call ->
                try {
                    val screen = screenField.get(call.thisObject) as WidgetTos
                    val activity = screen.activity as? AppActivity ?: return@PreHook
                    answer(call, activity, screen.mostRecentIntent.getBooleanExtra(ANNOUNCED_EXTRA, false))
                } catch (e: Throwable) {
                    logger.error("Couldn't answer the policy updates screen", e)
                }
            },
        )
    }

    private fun answer(call: XC_MethodHook.MethodHookParam, activity: AppActivity, announced: Boolean) {
        val store = StoreStream.getUserRequiredActions()
        val field = pendingAction
        call.result = null
        (call.args[0] as? View)?.isEnabled = false

        // This screen would open a new home screen when the app stops asking; it's only closed instead.
        activity.unsubscribeSignal.onNext(null)
        StoreStream.getDispatcherYesThisIsIntentional().schedule {
            try {
                val action = field.get(store)
                if (action == RequiredAction.AGREEMENTS || action == RequiredAction.TOS_UPDATE_ACKNOWLEDGMENT) {
                    field.set(store, RequiredAction.NONE)
                    store.markChanged()
                }
            } catch (e: Throwable) {
                logger.error("Couldn't clear the policy updates screen", e)
            }
            Utils.mainThread.post { activity.finish() }
        }
        Utils.threadPool.execute { send(if (announced) ACKNOWLEDGE else AGREE) }
    }

    private fun send(body: String) {
        try {
            Http.Request.newDiscordRNRequest("/users/@me/agreements", "PATCH").use { request ->
                request.setHeader("Content-Type", "application/json")
                val response = request.executeWithBody(body)
                if (response.ok()) return
                logger.warn("Discord didn't take the policy updates answer: HTTP ${response.statusCode}")
            }
        } catch (e: Throwable) {
            logger.warn("Couldn't send the policy updates answer: ${e.message}")
        }
        Utils.showToast("Couldn't reach Discord to confirm, so it may ask again later")
    }

    private companion object {
        /** [WidgetTos]' argument: whether the changes are only announced, not in effect yet. */
        const val ANNOUNCED_EXTRA = "intent_args_key"

        // The same fields Discord's own button sends.
        const val AGREE = """{"terms":true,"privacy":true}"""
        const val ACKNOWLEDGE = """{"acknowledgment":true}"""
    }
}
