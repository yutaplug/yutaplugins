package com.github.yutaplug.fixes.fakenitro

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import com.aliucord.Utils
import com.discord.stores.StoreInviteSettings
import com.discord.widgets.guilds.invite.WidgetGuildInvite
import com.github.yutaplug.fixes.FixAction
import com.github.yutaplug.fixes.FixOptionsPage
import com.github.yutaplug.fixes.updater.UpdaterUi

/** What the options pages of the community databases share: how they work, and the way to their Discord servers. */
internal object DatabaseGuide {
    /** Headers, each with its text, for the top of the page. */
    fun view(context: Context, vararg parts: Pair<String, String>): View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        for ((title, text) in parts) {
            addView(UpdaterUi.header(context, title))
            addView(FixOptionsPage.makeSubtext(context, text))
        }
    }

    /** A row that opens Discord's own invite screen, so nobody joins by tapping it by accident. */
    fun joinServer(name: String, code: String, description: String) = FixAction("Join the $name server", description) { context ->
        try {
            (WidgetGuildInvite::class.java.getField("Companion").get(null) as WidgetGuildInvite.Companion)
                .launch(context, StoreInviteSettings.InviteCode(code, "", null))
        } catch (e: Throwable) {
            Utils.launchUrl("https://discord.gg/$code")
        }
    }

    /** What the "Check for yours" rows tell after loading the list again; [found] is null when that failed. */
    fun tellChecked(what: String, found: Boolean?) = Utils.showToast(
        when (found) {
            null -> "Couldn't download the list. Try again later"
            true -> "You're in the list. Open your profile to see your $what"
            false -> "You're not in the list yet"
        },
    )
}
