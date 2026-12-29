package com.github.yutaplug.fixes.profilecaptcha

import android.content.Context
import com.aliucord.Utils
import com.aliucord.patcher.PreHook
import com.aliucord.utils.GsonUtils
import com.aliucord.utils.GsonUtils.fromJson
import com.aliucord.utils.GsonUtils.toJson
import com.discord.api.user.PatchUserBody
import com.discord.models.user.MeUser
import com.discord.nullserializable.NullSerializable
import com.discord.utilities.error.Error
import com.discord.widgets.settings.profile.SettingsUserProfileViewModel
import com.discord.widgets.settings.profile.SettingsUserProfileViewModel.ViewState.Loaded
import com.github.yutaplug.fixes.CaptchaRequests
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.OpenActivities
import org.json.JSONObject
import rx.subjects.PublishSubject
import java.lang.ref.WeakReference
import com.discord.api.user.User as ApiUser

/**
 * Saving your avatar, banner, banner color or bio is a `PATCH /users/@me`, which Discord may answer with a captcha.
 * 126.21 can't show one there, so the save failed. Discord's own save stays as it is: only when it was refused with a
 * captcha, the same change is sent again through [CaptchaRequests].
 */
internal class ProfileCaptchaFix :
    Fix(
        "ProfileCaptcha",
        "Saving your profile",
        "Fixes your avatar, banner or bio not saving when Discord asks for a captcha, by showing it.",
    ) {
    /**
     * The page's state when Save was tapped, since an update of your account while saving clears the page's changes.
     * Weak: Discord's running request holds it for as long as it's needed.
     */
    private var saved: Pair<WeakReference<SettingsUserProfileViewModel>, WeakReference<Loaded>>? = null

    /**
     * The page whose change is being sent again. Save can be tapped more than once while it's loading, and each tap is
     * a request that Discord refuses: only the first of them may ask for a captcha.
     */
    private var sendingAgain: WeakReference<SettingsUserProfileViewModel>? = null

    override fun start(context: Context) {
        patcher.patch(
            SettingsUserProfileViewModel::class.java.getDeclaredMethod("saveChanges", Context::class.java),
            PreHook { call ->
                val page = call.thisObject as SettingsUserProfileViewModel
                if (sendingAgain?.get() === page) {
                    call.result = null
                    return@PreHook
                }
                val state = page.viewState as? Loaded
                saved = state?.let { Pair(WeakReference(page), WeakReference(it)) }
            },
        )

        // What Discord runs when saving your account's profile failed (not a server's). It ends the loading screen.
        val failed = Class.forName("$PAGE\$saveUserChanges\$1")
        val pageOf = failed.getDeclaredField("this\$0").apply { isAccessible = true }
        patcher.patch(
            failed.getDeclaredMethod("invoke", Any::class.java),
            PreHook { call ->
                try {
                    val error = call.args[0] as? Error ?: return@PreHook
                    if (error.bodyText?.let { asksForCaptcha(it) } != true) return@PreHook
                    val page = pageOf.get(call.thisObject) as SettingsUserProfileViewModel
                    if (sendingAgain?.get() !== page) sendAgain(page, stateOf(page) ?: return@PreHook)
                    // The loading screen stays, and Discord's message about updating the app isn't shown.
                    error.setShowErrorToasts(false)
                    call.result = null
                } catch (e: Throwable) {
                    logger.error("Couldn't save the profile with a captcha", e)
                }
            },
        )
    }

    override fun stop(context: Context) {
        saved = null
        sendingAgain = null
    }

    private fun asksForCaptcha(answer: String): Boolean = try {
        JSONObject(answer).optString("captcha_sitekey").isNotEmpty()
    } catch (_: Throwable) {
        // Not JSON, like Cloudflare's pages.
        false
    }

    private fun stateOf(page: SettingsUserProfileViewModel): Loaded? {
        val tapped = saved?.takeIf { it.first.get() === page }?.second?.get()
        return tapped ?: page.viewState as? Loaded
    }

    private fun sendAgain(page: SettingsUserProfileViewModel, state: Loaded) {
        val bio: NullSerializable<String>? = when {
            !state.isBioChanged -> null
            else -> state.currentBio?.let { NullSerializable.b(it) } ?: NullSerializable.a(null, 1)
        }
        val change = PatchUserBody(state.currentAvatar, state.currentBannerImage, state.currentBannerColorHex, bio)
        // Written like Discord's request, so a picked recent avatar is sent as its id here too.
        val body = JSONObject(GsonUtils.gsonRestApi.toJson(change))
        sendingAgain = WeakReference(page)
        CaptchaRequests.send({ OpenActivities.front() }, logger, "/users/@me", "PATCH", body) { response, problem ->
            sendingAgain = null
            if (response == null) {
                Utils.showToast(problem ?: "Couldn't save your profile.", true)
                endLoading(page)
                return@send
            }
            try {
                showSaved(page, state, GsonUtils.gsonRestApi.fromJson(response, ApiUser::class.java))
            } catch (e: Throwable) {
                // It's saved all the same; Discord sends the change by itself.
                logger.error("Couldn't show the saved profile", e)
                endLoading(page)
            }
        }
    }

    /** What Discord does after its own save: shows the new profile and ends the loading screen. */
    private fun showSaved(page: SettingsUserProfileViewModel, state: Loaded, user: ApiUser) {
        val done = Class.forName("$PAGE\$saveUserChanges\$2")
        val action = done.getConstructor(SettingsUserProfileViewModel::class.java, MeUser::class.java, Loaded::class.java)
            .newInstance(page, state.user, state)
        done.getDeclaredMethod("invoke", Any::class.java).invoke(action, user)
    }

    private fun endLoading(page: SettingsUserProfileViewModel) {
        try {
            @Suppress("UNCHECKED_CAST")
            val events = SettingsUserProfileViewModel::class.java.getDeclaredField("eventSubject")
                .apply { isAccessible = true }
                .get(page) as PublishSubject<SettingsUserProfileViewModel.Event>
            events.onNext(SettingsUserProfileViewModel.Event.UserUpdateRequestCompleted.INSTANCE)
        } catch (e: Throwable) {
            logger.error("Couldn't end the loading screen", e)
        }
    }

    private companion object {
        const val PAGE = "com.discord.widgets.settings.profile.SettingsUserProfileViewModel"
    }
}
