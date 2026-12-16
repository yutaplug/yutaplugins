package com.github.yutaplug.fixes.onboarding

import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.fragments.SettingsPage
import com.discord.stores.StoreStream
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.github.yutaplug.fixes.updater.UpdaterUi
import com.lytefast.flexinput.R

/** The questions a server asks when you join it. Leaving without Finish keeps them for later. */
internal class JoinQuestionsPage(private val guildId: Long, private val onboarding: ServerOnboarding) : SettingsPage() {
    override fun onViewBound(view: View) {
        super.onViewBound(view)
        val context = linearLayout.context
        linearLayout.setBackgroundColor(ThemeUi.color(context, "colorBackgroundPrimary", Color.DKGRAY))
        linearLayout.setPadding(0, ThemeUi.dp(context, 8), 0, ThemeUi.dp(context, 16))
        setActionBarTitle(StoreStream.getGuilds().getGuild(guildId)?.name ?: "Welcome")
        val side = ThemeUi.dp(context, 12)
        addView(
            TextView(context, null, 0, R.i.UiKit_TextView_Semibold).apply {
                text = "Customization Questions"
                textSize = 18f
                setPadding(side, ThemeUi.dp(context, 8), side, 0)
            },
        )
        addView(
            TextView(context, null, 0, R.i.UiKit_TextView_Subtext).apply {
                text = "Answer questions to get access to more channels and roles. You can change your answers later."
                setPadding(side, 0, side, ThemeUi.dp(context, 12))
            },
        )
        val asked = onboarding.questions.filter { it.whenJoining }
        val cards = QuestionCards(context, asked, onboarding.chosen) {}
        addView(cards.view)
        val button = UpdaterUi.button(context, "Finish", UpdaterUi.Kind.PRIMARY) { finishTapped(it, asked, cards) }
        button.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ThemeUi.dp(context, 44))
            .apply { setMargins(side, 0, side, side) }
        addView(button)
    }

    private fun finishTapped(button: View, asked: List<Question>, cards: QuestionCards) {
        val missing = cards.missing()
        if (missing != null) {
            Utils.showToast("\"${missing.title}\" needs an answer")
            return
        }
        button.isEnabled = false
        complete(guildId, onboarding, asked, HashSet(cards.chosen)) { error ->
            button.isEnabled = true
            if (error == null) {
                ChannelListParts.activityOf(button.context)?.finish()
            } else {
                Utils.showToast("Couldn't save your answers: $error")
            }
        }
    }

    companion object {
        /**
         * Completes [guildId]'s onboarding with [chosen], then lists only the server's default channels and those of
         * the answers. [done] runs on the main thread with an error, or null.
         */
        fun complete(guildId: Long, onboarding: ServerOnboarding, asked: List<Question>, chosen: Set<Long>, done: (String?) -> Unit) {
            OnboardingApi.answer(Logger("Fixes/Onboarding"), guildId, onboarding, asked, chosen, true) { error ->
                if (error == null) {
                    OnboardingFix.current?.completed(guildId)
                    val channels = onboarding.channelsOf(chosen) + onboarding.defaultChannelIds
                    // With no channels to follow, hiding the others would leave an empty server.
                    if (channels.isNotEmpty()) OnboardingFix.current?.followed?.follow(guildId, channels, true)
                }
                done(error)
            }
        }
    }
}
