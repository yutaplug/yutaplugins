package com.github.yutaplug.fixes.fakenitro

import android.content.Context
import android.view.View
import androidx.fragment.app.FragmentActivity
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixAction
import com.github.yutaplug.fixes.OpenActivities
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.github.yutaplug.fixes.profilestyles.ProfileLooks

/**
 * Profile colors without Nitro, hidden in the bio ([HiddenColors]). Profile effects reads them with the rest of a
 * profile's looks and draws them like real ones, which always come first.
 */
internal class FakeColorsFix :
    Fix(
        "FakeProfileColors",
        "Fake profile colors",
        "Shows the profile colors people without Nitro hid in their About Me (3y3), as Vencord's FakeProfileThemes " +
            "does. You can hide your own in its options. Needs Profile effects with its Profile colors on.",
    ) {
    override val fixActions
        get() = listOf(
            FixAction("Choose your colors", "Hides two colors in your About Me, or takes them out.") { context ->
                val screen = ChannelListParts.activityOf(context) ?: OpenActivities.front() as? FragmentActivity
                if (screen != null) FakeColorsSheet().show(screen.supportFragmentManager, FakeColorsSheet.TAG)
            },
        )

    override fun optionsPreview(context: Context): View = DatabaseGuide.view(
        context,
        "How it works" to
            "The two colors are written at the end of your About Me with characters nobody can see. Only people with " +
            "this option, or a mod that knows such colors, like Vencord, see your profile in them. They take up a " +
            "bit of your About Me's length. Colors from Nitro always come first.",
    )

    override fun start(context: Context) {
        ProfileLooks.hiddenColors = true
    }

    override fun stop(context: Context) {
        ProfileLooks.hiddenColors = false
    }
}
