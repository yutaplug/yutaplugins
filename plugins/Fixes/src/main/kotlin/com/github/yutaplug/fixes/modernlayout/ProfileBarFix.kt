package com.github.yutaplug.fixes.modernlayout

import android.content.Context
import com.aliucord.patcher.Hook
import com.discord.views.user.UserAvatarPresenceView
import com.discord.widgets.tabs.TabsHostBottomNavigationView
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption
import java.lang.ref.WeakReference

/**
 * Newer Discord's floating bar with your profile ([ProfileBar]). Made on Discord's own update of the tabs, which also
 * runs each time the home screen is back in front, so it needs no restart.
 */
internal class ProfileBarFix :
    Fix(
        "ModernProfileBar",
        "Floating profile bar",
        "A floating card with your picture, name and status takes the place of the tabs at the bottom, with Friends, " +
            "Search and a bell for your mentions next to it. Tap your name for your settings, or hold it to change your " +
            "status. Tap it again to go back. Pick the icons in its options.",
    ) {
    private val bars = ArrayList<WeakReference<ProfileBar>>()

    private val tapAgain = FixOption(
        "profileBarTapAgain",
        "Tap again to go back",
        "In your settings, tapping your name again goes back to your servers and messages. The Friends and Mentions icons " +
            "do the same. When off, a Home button shows on those screens instead.",
        true,
    )
    private val friends = FixOption(
        "profileBarFriends",
        "Friends icon",
        "Opens your friends list, which has no other button while the bar takes the place of the tabs.",
        true,
    )
    private val search = FixOption(
        "profileBarSearch",
        "Search icon",
        "Opens search. The box above your direct messages opens it too.",
        true,
    )
    private val mentions = FixOption("profileBarMentions", "Mentions icon", "The bell, which opens your recent mentions.", true)

    override val fixOptions = listOf(tapAgain, friends, search, mentions)

    override fun start(context: Context) {
        val shown = ProfileBar.Shown(isOptionOn(tapAgain), isOptionOn(friends), isOptionOn(search), isOptionOn(mentions))
        patcher.patch(
            TabsHostBottomNavigationView::class.java.declaredMethods.first { it.name == "updateView" },
            Hook { call ->
                try {
                    val tabs = call.thisObject as TabsHostBottomNavigationView
                    val bar = ProfileBar.of(tabs) ?: ProfileBar.make(tabs)?.also { made ->
                        bars.removeAll { it.get() == null }
                        bars.add(WeakReference(made))
                    }
                    bar?.update(call.args[0], shown)
                } catch (e: Throwable) {
                    logger.error("Couldn't make the profile bar", e)
                }
            },
        )
        // Only the You tab and profiles have this picture. It gets each change of your name and status.
        patcher.patch(
            UserAvatarPresenceView::class.java.getDeclaredMethod("a", UserAvatarPresenceView.a::class.java),
            Hook { call ->
                try {
                    ProfileBar.around(call.thisObject as UserAvatarPresenceView)
                        ?.show(call.args[0] as UserAvatarPresenceView.a)
                } catch (e: Throwable) {
                    logger.error("Couldn't show your name and status", e)
                }
            },
        )
    }

    override fun stop(context: Context) {
        for (bar in bars) bar.get()?.undo()
        bars.clear()
    }
}
