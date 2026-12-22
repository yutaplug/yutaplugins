package com.github.yutaplug.fixes.serverlinks

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import com.aliucord.Utils
import com.discord.stores.StoreStream
import com.discord.utilities.spans.ClickableSpan
import com.discord.utilities.textprocessing.MessageParseState
import com.discord.utilities.textprocessing.MessageRenderContext
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.markdown.ChatNode
import com.github.yutaplug.fixes.markdown.ChatParser
import com.github.yutaplug.fixes.markdown.ChatRule
import com.github.yutaplug.fixes.markdown.ChatSpec
import com.github.yutaplug.fixes.markdown.GameSheet
import com.github.yutaplug.fixes.markdown.IconInMention
import com.github.yutaplug.fixes.onboarding.ChannelsPage
import com.github.yutaplug.fixes.onboarding.OnboardingFix
import com.github.yutaplug.fixes.onboarding.ServerChannels
import java.util.concurrent.ConcurrentHashMap
import java.util.regex.Matcher
import java.util.regex.Pattern

/** The same pattern as Discord's client. */
private val SERVER_LINK: Pattern = Pattern.compile("^<id:(home|browse|customize|guide|linked-roles)(?::(\\d{1,19}))?>")

/** `<id:customize>` and the like: a link to one of the server's own pages, drawn like a mention with the page's icon. */
internal class ServerLinkRule : ChatRule(SERVER_LINK) {
    override fun parse(match: Matcher, parser: ChatParser, state: MessageParseState): ChatSpec =
        ChatSpec(ServerLinkNode(match.group(1)!!, match.group(2)?.toLongOrNull() ?: 0L), state)
}

private class ServerLinkNode(private val page: String, private val roleId: Long) : ChatNode() {
    override fun render(builder: SpannableStringBuilder, context: MessageRenderContext) {
        val ctx = context.context
        val background = ThemeUi.color(ctx, "theme_chat_mention_background", Color.TRANSPARENT)
        val foreground = ThemeUi.color(ctx, "theme_chat_mention_foreground", Color.WHITE)
        val from = builder.length
        val icon = ServerLinkIcons.get(
            when (page) {
                "home", "guide" -> "ic_server_guide"
                "linked-roles" -> "ic_linked_roles"
                else -> "ic_browse_channels"
            },
        )
        if (icon != null) {
            builder.append('\uFFFC')
            builder.setSpan(IconInMention(icon, background, foreground), from, from + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        builder.append(
            when (page) {
                "home", "guide" -> "Server Guide"
                "linked-roles" -> "Linked Roles"
                "customize" -> "Channels & Roles"
                else -> "Browse Channels"
            },
        )
        if (page == "linked-roles" && roleId != 0L) context.roles?.get(roleId)?.let { builder.append(" › ").append(it.g()) }
        val looks = arrayOf<Any>(
            StyleSpan(Typeface.BOLD),
            ForegroundColorSpan(foreground),
            BackgroundColorSpan(background),
            ClickableSpan(foreground, false, null, { tapped ->
                ServerLinks.open(tapped.context, page, roleId)
                kotlin.Unit.a
            }),
        )
        for (look in looks) builder.setSpan(look, from, builder.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
}

/** The links' three icons, read once. */
internal object ServerLinkIcons {
    private val icons = ConcurrentHashMap<String, Bitmap>()

    fun get(name: String): Bitmap? {
        icons[name]?.let { return it }
        val own = GameSheet.fixResources ?: return null
        val id = own.getIdentifier(name, "drawable", "com.github.yutaplug.fixes")
        val icon = (if (id == 0) null else BitmapFactory.decodeResource(own, id)) ?: return null
        icons[name] = icon
        return icon
    }

    fun clear() = icons.clear()
}

internal object ServerLinks {
    /** Opens a page of the server whose channel is open. Like Discord's, the links do nothing in a DM. */
    fun open(context: Context, page: String, roleId: Long) {
        val guildId = StoreStream.getChannels().getChannel(StoreStream.getChannelsSelected().id)?.i() ?: 0L
        val guild = if (guildId == 0L) null else StoreStream.getGuilds().getGuild(guildId)
        if (guild == null) {
            Utils.showToast("This link only works in a server")
            return
        }
        if (page == "linked-roles") {
            val yours = StoreStream.getGuilds().getMember(guildId, StoreStream.getUsers().me.id)?.roles
            val known = StoreStream.getGuilds().roles[guildId]?.containsKey(roleId) == true
            // A role you already have opens the list, as in Discord.
            val one = known && yours?.contains(roleId) != true
            Utils.openPageWithProxy(context, if (one) LinkedRolePage(guildId, roleId) else LinkedRolesPage(guildId))
            return
        }
        if (!ServerChannels.canBrowse(guild)) {
            Utils.showToast("This server doesn't have this page")
            return
        }
        if (page == "home" || page == "guide") {
            Utils.openPageWithProxy(context, ServerGuidePage(guildId))
        } else if (OnboardingFix.current == null) {
            Utils.showToast("Turn on \"Onboarding and Browse Channels\" in Fixes' settings to open this", true)
        } else {
            Utils.openPageWithProxy(context, ChannelsPage(guildId, page == "browse"))
        }
    }
}
