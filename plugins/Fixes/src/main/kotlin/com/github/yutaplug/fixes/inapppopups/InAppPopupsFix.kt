package com.github.yutaplug.fixes.inapppopups

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.text.SpannableStringBuilder
import androidx.fragment.app.FragmentActivity
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.models.guild.Guild
import com.discord.models.member.GuildMember
import com.discord.models.message.Message
import com.discord.stores.StoreStream
import com.discord.utilities.guildautomod.AutoModUtils
import com.discord.utilities.icon.IconUtils
import com.discord.widgets.notice.NoticePopup
import com.discord.widgets.notice.NoticePopupChannel
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.notificationtext.AutoModText
import java.util.concurrent.ConcurrentHashMap

/**
 * Discord's popups at the top of the screen (in-app message notifications, from servers and DMs, and its other
 * notices) time their auto-close with a ValueAnimator. With Battery saver or "Remove animations" on, that animator ends
 * at once, so the popup closes as soon as it opens. And on touch-down Discord stops the countdown by ending it, which
 * closes the popup and drops its click before the finger lifts, so tapping one never opens the message.
 *
 * Each popup is given no auto-close period (so Discord makes no animator, and a tap goes through to its click), and
 * is closed after the same period by a Handler timer instead, once it's actually on screen.
 *
 * A server message's popup also takes its names from the published copy of the server's members, on another thread than
 * the one handling the message. That copy is only renewed once the message is fully handled, so when the popup is
 * quicker, someone whose member data only came with this message shows with their username instead of their server
 * nickname. The names are looked up in the live members instead.
 *
 * A message in a voice or stage channel's chat gets no picture: Discord uses the server's icon only for the channel
 * types it counts as text, and asks for the channel's own icon (which only group DMs have) for the others. The popup
 * then keeps its placeholder, a default profile picture. Those get the server's icon too.
 */
internal class InAppPopupsFix :
    Fix(
        "InAppPopupsFix",
        "In-app notifications",
        "Fixes the notifications shown at the top of the screen while you use the app: tapping one opens the " +
            "message, they no longer close right away with Battery saver or animations turned off, and people always " +
            "show with their server nickname. Messages from the chat of a voice or stage channel show the server's icon.",
    ) {
    private val main = Handler(Looper.getMainLooper())

    /** Auto-close periods taken away from popups not shown yet, by notice name. */
    private val periods = ConcurrentHashMap<String, Int>()

    /** The popup on screen that a timer will close. Closing closes every popup, so only the newest one's timer runs. */
    private var showing: String? = null
    private val close = Runnable {
        val name = showing ?: return@Runnable
        showing = null
        try {
            // NoticePopup's private dismiss(String), through its synthetic accessor (Kotlin can't call those directly).
            NoticePopup::class.java.getDeclaredMethod("access\$dismiss", NoticePopup::class.java, String::class.java)
                .invoke(null, NoticePopup.INSTANCE, name)
        } catch (e: Throwable) {
            logger.error("Couldn't close the popup", e)
        }
    }

    override fun start(context: Context) {
        patchNames()
        patchServerIcon()
        patchAutoMod()
        patcher.patch(
            NoticePopup::class.java.getDeclaredMethod(
                "enqueue",
                String::class.java, CharSequence::class.java, CharSequence::class.java, CharSequence::class.java,
                android.graphics.drawable.Drawable::class.java, String::class.java, android.graphics.drawable.Drawable::class.java,
                List::class.java, String::class.java, Integer::class.java, android.graphics.drawable.Drawable::class.java,
                Integer::class.java, List::class.java, Function1::class.java, Function1::class.java,
            ),
            PreHook { call ->
                val seconds = call.args[PERIOD_ARG] as? Int ?: return@PreHook
                periods[call.args[0] as String] = seconds
                call.args[PERIOD_ARG] = null
            },
        )

        // Discord's display function for a queued popup; true when it was shown. (jadx calls it invoke2.)
        val display = Class.forName("com.discord.widgets.notice.NoticePopup\$enqueue\$notice\$1")
        val nameField = display.getDeclaredField("\$noticeName").apply { isAccessible = true }
        patcher.patch(
            display.getDeclaredMethod("invoke", FragmentActivity::class.java),
            Hook { call ->
                if (call.result != true) return@Hook
                val name = nameField.get(call.thisObject) as? String ?: return@Hook
                val seconds = periods.remove(name) ?: return@Hook
                main.removeCallbacks(close)
                showing = name
                main.postDelayed(close, seconds * 1000L)
            },
        )
    }

    /** Makes a server message's popup with the current members (once per popup, on a computation thread). */
    private fun patchNames() {
        patcher.patch(
            NoticePopupChannel::class.java.declaredMethods.single { it.name == "createModel" },
            PreHook { call ->
                val message = call.args[MESSAGE_ARG] as Message
                val guildId = message.guildId ?: return@PreHook
                @Suppress("UNCHECKED_CAST")
                val published = call.args[MEMBERS_ARG] as Map<Long, GuildMember>
                val live = StoreStream.getGuilds().`getGuildMembersComputedInternal$app_productionGoogleRelease`()[guildId]
                    ?: return@PreHook
                // Only the people the popup names: a server can have thousands of members loaded.
                val members = HashMap<Long, GuildMember>()
                fun add(id: Long) {
                    (live[id] ?: published[id])?.let { members[id] = it }
                }
                message.author?.let { add(it.id) }
                message.mentions?.forEach { add(it.id) }
                message.interaction?.c()?.let { add(it.id) }
                call.args[MEMBERS_ARG] = members
            },
        )
    }

    /** Says what an AutoMod alert is about: Discord only knows a message's text and its embed's title, and it has neither. */
    private fun patchAutoMod() {
        patcher.patch(
            NoticePopupChannel::class.java.declaredMethods.single { it.name == "createModel" },
            Hook { call ->
                val message = call.args[MESSAGE_ARG] as Message
                if (message.type != AutoModText.MESSAGE_TYPE || !message.content.isNullOrEmpty()) return@Hook
                val embed = message.embeds?.firstOrNull() ?: return@Hook
                val body = (call.result as? NoticePopupChannel.Model)?.noticeBody as? SpannableStringBuilder ?: return@Hook
                // So far it's only the author's name. (c() is the embed's description.)
                body.append(AutoModText.of(embed.c()) { AutoModUtils.INSTANCE.getEmbedFieldValue(embed, it) })
            },
        )
    }

    /** Gives a server message's popup that got no picture the server's icon, as text channels have. */
    private fun patchServerIcon() {
        patcher.patch(
            NoticePopupChannel::class.java.declaredMethods.single { it.name == "createModel" },
            Hook { call ->
                val model = call.result as? NoticePopupChannel.Model ?: return@Hook
                if (model.noticeIconUrl != null) return@Hook
                val guild = call.args[GUILD_ARG] as? Guild ?: return@Hook
                call.result = NoticePopupChannel.Model(
                    model.noticeTitle,
                    model.noticeSubtitle,
                    model.noticeBody,
                    IconUtils.getForGuild(guild, IconUtils.DEFAULT_ICON_BLURPLE),
                    model.noticeBodyBackgroundDrawable,
                    model.noticeBodyImageUrl,
                    model.noticeBodyImageDrawable,
                    model.noticeIconTopRight,
                    model.onClickTopRightIcon,
                    model.noticeStickers,
                )
            },
        )
    }

    override fun stop(context: Context) {
        main.removeCallbacks(close)
        showing = null
        periods.clear()
    }

    private companion object {
        /** enqueue's auto-close period in seconds (null: stays until dismissed). */
        const val PERIOD_ARG = 11

        /** createModel's message, its server (null in DMs), and the server's members by user id. */
        const val MESSAGE_ARG = 1
        const val GUILD_ARG = 2
        const val MEMBERS_ARG = 4
    }
}
