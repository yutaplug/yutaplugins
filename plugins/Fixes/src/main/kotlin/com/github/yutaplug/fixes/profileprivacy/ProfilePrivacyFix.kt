package com.github.yutaplug.fixes.profileprivacy

import android.content.Context
import android.view.View
import android.view.ViewGroup
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.app.AppFragment
import com.discord.widgets.settings.WidgetSettingsPrivacy
import com.github.yutaplug.fixes.Fix
import java.lang.ref.WeakReference

/** Newer Discord's profile privacy settings, above "Who can add you as a friend" in Privacy & Safety. */
internal class ProfilePrivacyFix :
    Fix(
        "ProfilePrivacy",
        "Profile privacy",
        "Adds newer Discord's profile options to Privacy & Safety: who can see your full profile, and whether friends " +
            "are told when you update it.",
    ) {
    /** The section on the page that's open, or was last. */
    private var section: WeakReference<SharingSection>? = null

    override fun start(context: Context) {
        patcher.patch(
            WidgetSettingsPrivacy::class.java.getDeclaredMethod("onViewBoundOrOnResume"),
            Hook { call ->
                try {
                    show((call.thisObject as AppFragment).view ?: return@Hook)
                } catch (e: Throwable) {
                    logger.error("Couldn't show the profile privacy options", e)
                }
            },
        )
    }

    override fun stop(context: Context) {
        section?.get()?.let { (it.parent as? ViewGroup)?.removeView(it) }
        section = null
    }

    private fun show(page: View) {
        val header = page.findViewById<View>(Utils.getResId("settings_privacy_friend_source_header", "id")) ?: return
        val list = header.parent as? ViewGroup ?: return
        // The page comes back from another screen with its section still there.
        val shown = section?.get()?.takeIf { it.parent === list } ?: SharingSection(header.context, logger).also {
            list.addView(it, list.indexOfChild(header))
            section = WeakReference(it)
        }
        shown.load()
    }
}
