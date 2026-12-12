package com.github.yutaplug.fixes.identity

import android.content.Context
import android.view.View
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.widgets.settings.profile.SettingsUserProfileViewModel
import com.discord.widgets.settings.profile.WidgetEditUserOrGuildMemberProfile
import com.discord.widgets.user.profile.UserProfileHeaderView
import com.discord.widgets.user.profile.UserProfileHeaderViewModel
import com.discord.models.user.CoreUser
import com.discord.models.user.MeUser
import com.discord.stores.StoreStream
import com.aliucord.api.rn.user.RNUserProfile
import com.aliucord.api.rn.user.UserProfileData
import com.aliucord.wrappers.users.globalName
import com.github.yutaplug.fixes.Fix
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/**
 * Display names and pronouns, as on newer Discord: Edit Profile gets a Display Name and a Pronouns field (server
 * profiles get Pronouns for that server). They're saved with the Save button, solving a captcha when Discord asks.
 *
 * Discord's own Save button and "discard changes?" check only know about its own fields, so the hooks are on the
 * code that uses them: the screen's state updates (which show or hide the button) and its back-press handler.
 */
internal class DisplayNamePronounsFix :
    Fix(
        "ProfileIdentity",
        "Display name and pronouns",
        "Change your display name and pronouns (and your pronouns in each server) from Edit Profile, like on newer Discord.",
    ) {
    /**
     * Each Edit Profile screen's editor. Weak: the editor holds its screen, and the screen's Save button (its click
     * listener) keeps the editor alive for as long as the screen's view is there.
     */
    private val editors = WeakHashMap<WidgetEditUserOrGuildMemberProfile, WeakReference<IdentityEditor>>()

    /** Every profile header and what it last showed, to redraw yours after a change (it skips "equal" users). */
    private val headers = WeakHashMap<UserProfileHeaderView, UserProfileHeaderViewModel.ViewState.Loaded>()

    override fun start(context: Context) {
        patcher.patch(
            UserProfileHeaderView::class.java.getDeclaredMethod("updateViewState", UserProfileHeaderViewModel.ViewState.Loaded::class.java),
            Hook { call ->
                headers[call.thisObject as UserProfileHeaderView] = call.args[0] as UserProfileHeaderViewModel.ViewState.Loaded
            },
        )
        val screenClass = WidgetEditUserOrGuildMemberProfile::class.java
        patcher.patch(
            screenClass.getDeclaredMethod("onViewBound", View::class.java),
            Hook { call ->
                val screen = call.thisObject as WidgetEditUserOrGuildMemberProfile
                val editor = IdentityEditor(this, screen)
                editors[screen] = WeakReference(editor)
                // Replaces Discord's own listener, which IdentityEditor calls after saving its fields.
                (call.args[0] as View).findViewById<View>(Utils.getResId("save_fab", "id"))?.setOnClickListener { editor.save() }
            },
        )

        // Each state of the screen, right after Discord drew it (and set its Save button for its own changes).
        val stateClass = Class.forName("com.discord.widgets.settings.profile.WidgetEditUserOrGuildMemberProfile\$onViewBoundOrOnResume\$1")
        val stateScreen = stateClass.getDeclaredField("this\$0").apply { isAccessible = true }
        patcher.patch(
            stateClass.getDeclaredMethod("invoke", SettingsUserProfileViewModel.ViewState::class.java),
            Hook { call ->
                val loaded = call.args[0] as? SettingsUserProfileViewModel.ViewState.Loaded ?: return@Hook
                val editor = editors[stateScreen.get(call.thisObject)]?.get() ?: return@Hook
                try {
                    editor.onState(loaded)
                } catch (e: Throwable) {
                    logger.error("Could not add the display name and pronouns fields", e)
                }
            },
        )

        // Back: Discord only asks before dropping its own changes; ask for these when they're the only ones.
        val backClass = Class.forName("com.discord.widgets.settings.profile.WidgetEditUserOrGuildMemberProfile\$configureUI\$3")
        val backScreen = backClass.getDeclaredField("this\$0").apply { isAccessible = true }
        val backState = backClass.getDeclaredField("\$viewState").apply { isAccessible = true }
        patcher.patch(
            backClass.getDeclaredMethod("call"),
            PreHook { call ->
                val screen = backScreen.get(call.thisObject) as? WidgetEditUserOrGuildMemberProfile ?: return@PreHook
                val editor = editors[screen]?.get() ?: return@PreHook
                val loaded = backState.get(call.thisObject) as? SettingsUserProfileViewModel.ViewState.Loaded
                if (editor.leaving || !editor.changed || loaded == null || loaded.isEditingBio || loaded.isDirty) return@PreHook
                call.result = true
                editor.confirmLeaving { screen.activity?.onBackPressed() }
            },
        )
    }

    override fun stop(context: Context) {
        editors.clear()
        headers.clear()
    }

    /**
     * Shows a saved display name and/or pronouns (null: not changed; empty: removed) everywhere right away. Discord
     * updates its user store from the gateway, but headers already drawn compare users without these fields and
     * keep the old name, and Aliucord's Pronouns core plugin reads pronouns from the cached profile.
     */
    fun showSaved(name: String?, pronouns: String?, screenProfile: Any?) {
        val me = StoreStream.getUsers().me ?: return
        if (name != null) {
            val value = name.takeIf { it.isNotEmpty() }
            me.globalName = value
            for (state in ArrayList(headers.values)) {
                when (val user = state.user) {
                    is MeUser -> if (user.id == me.id) user.globalName = value
                    is CoreUser -> if (user.id == me.id) user.globalName = value
                }
            }
        }
        if (pronouns != null) {
            try {
                val field = UserProfileData::class.java.getDeclaredField("pronouns").apply { isAccessible = true }
                for (profile in listOf(StoreStream.getUserProfile().getUserProfile(me.id), screenProfile)) {
                    (profile as? RNUserProfile)?.userProfile?.let { field.set(it, pronouns.takeIf { text -> text.isNotEmpty() }) }
                }
            } catch (e: Throwable) {
                logger.error("Could not update the cached pronouns", e)
            }
        }
        for ((header, state) in ArrayList(headers.entries)) {
            if (state.user.id != me.id || !header.isAttachedToWindow) continue
            try {
                header.updateViewState(state)
            } catch (e: Throwable) {
                logger.error("Could not redraw a profile header", e)
            }
        }
    }
}
