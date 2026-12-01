package com.github.yutaplug.fixes.layout

import android.content.Context
import com.aliucord.patcher.PreHook
import com.discord.widgets.friends.FriendsListViewModel
import com.github.yutaplug.fixes.Fix

/**
 * Hides the "Find your friends" card (contact sync) at the top of the friends list. The view model builds the
 * list's sections with it as their last part; it's left out there.
 */
internal class HideFindFriendsFix :
    Fix(
        "HideFindFriends",
        "Hide Find your friends",
        "Hides the Find your friends card (syncing your contacts) at the top of the friends list.",
    ) {
    override val alsoReplaces get() = listOf("LayoutController")

    override fun start(context: Context) {
        val sections = FriendsListViewModel.ListSections::class.java.declaredConstructors.first {
            it.parameterTypes.size == 6 && it.parameterTypes[5] == FriendsListViewModel.Item.ContactSyncUpsell::class.java
        }
        patcher.patch(sections, PreHook { call -> call.args[5] = null })
    }

    override fun stop(context: Context) {}
}
