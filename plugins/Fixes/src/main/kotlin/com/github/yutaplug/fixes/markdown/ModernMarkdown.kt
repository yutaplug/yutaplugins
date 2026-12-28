package com.github.yutaplug.fixes.markdown

import android.content.Context
import android.text.SpannableStringBuilder
import android.view.View
import android.widget.TextView
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.api.activity.Activity
import com.discord.models.presence.Presence
import com.discord.utilities.presence.PresenceUtils
import com.discord.widgets.user.profile.UserProfileHeaderView
import com.discord.widgets.user.profile.UserStatusPresenceCustomView
import com.github.yutaplug.fixes.ThemeUi
import com.discord.api.message.embed.EmbedType
import com.discord.utilities.view.text.LinkifiedTextView
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemEmbed
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.discord.widgets.chat.list.entries.EmbedEntry
import com.discord.simpleast.code.CodeNode
import com.discord.simpleast.core.parser.Parser
import com.discord.utilities.textprocessing.AstRenderer
import com.discord.utilities.textprocessing.DiscordParser
import com.discord.utilities.textprocessing.MessageParseState
import com.discord.utilities.textprocessing.MessagePreprocessor
import com.discord.utilities.textprocessing.MessageRenderContext
import com.discord.utilities.textprocessing.node.BasicRenderContext
import com.discord.utilities.textprocessing.node.EditedMessageNode
import com.discord.utilities.textprocessing.node.UrlNode
import com.discord.utilities.textprocessing.node.ZeroSpaceWidthNode
import com.facebook.drawee.span.DraweeSpanStringBuilder
import com.aliucord.Utils
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixAction
import com.github.yutaplug.fixes.serverlinks.GuideProgress
import com.github.yutaplug.fixes.serverlinks.ServerLinkIcons
import java.io.File
import java.util.WeakHashMap
import com.discord.utilities.view.text.SimpleDraweeSpanTextView as ChatTextView
import com.facebook.drawee.span.SimpleDraweeSpanTextView as FrescoTextView

/**
 * Current Discord Markdown in messages, replies, forum posts and embeds: [ChatMarkdown] parses them instead of
 * Discord's parser, and Discord's renderer draws the result. Masked links, `ansi`/`diff` code blocks and game mentions
 * are drawn by this fix too. Code blocks have newer Discord's copy button: tapping one copies its code.
 */
internal class ModernMarkdown :
    Fix(
        "MarkdownFix",
        "Markdown",
        "Adds current Discord Markdown such as #, ##, ### headings, -# subtext, bulleted and numbered lists and " +
            "[masked links](https://example.com), and fixes code blocks and broken forum posts. Tap a code block " +
            "to copy its code.",
    ) {
    override val alsoReplaces get() = listOf("CopyCodeBlocks", "BetterCodeBlocks")

    private var games: GameMentions? = null

    /** The text views showing Markdown, so new sizes and colors and loaded game mentions show at once. */
    private val views = WeakHashMap<TextView, Boolean>()

    /** The status sheet's line with your own status, a plain text view, while it has a game mention. */
    private val ownStatuses = WeakHashMap<TextView, Boolean>()

    private val chatTextBuilder by lazy {
        ChatTextView::class.java.getDeclaredField("mDraweeStringBuilder").apply { isAccessible = true }
    }

    override val fixActions
        get() = listOf(
            FixAction("Markdown appearance", "How Markdown looks in chat.", isPage = true) {
                Utils.openPageWithProxy(it, MarkdownPage(settings, this))
            },
        )

    override fun start(context: Context) {
        val mentions = GameMentions(File(context.cacheDir, "MarkdownFix-games")) { refresh() }
        games = mentions
        GameSheet.fixResources = resources
        val markdown = ChatMarkdown(settings, mentions)
        patchMessages(markdown)
        patchEmbeds(markdown)
        // Code blocks' copy icon, before Discord's message text sees the tap ([CodeCopyTouch]).
        patcher.patch(
            LinkifiedTextView.ClickableSpanOnTouchListener::class.java.getDeclaredMethod(
                "onTouch",
                android.view.View::class.java,
                android.view.MotionEvent::class.java,
            ),
            PreHook { call ->
                try {
                    if (CodeCopyTouch.handle(call.args[0] as android.view.View, call.args[1] as android.view.MotionEvent)) {
                        call.result = true
                    }
                } catch (e: Throwable) {
                    logger.error("Could not handle a code block's copy button", e)
                }
            },
        )
        patchMaskedLinks(markdown)
        patchCodeColors()
        patchTextViews(mentions)
        patchStatuses(mentions)
    }

    override fun stop(context: Context) {
        ownStatuses.clear()
        games?.stop()
        games = null
        GameSheet.fixResources = null
        GuideProgress.stop()
        ServerLinkIcons.clear()
        views.clear()
    }

    /** Messages, reply previews and forum posts all go through [DiscordParser.parseChannelMessage]. */
    private fun patchMessages(markdown: ChatMarkdown) {
        val method = DiscordParser::class.java.getDeclaredMethod(
            "parseChannelMessage",
            Context::class.java,
            String::class.java,
            MessageRenderContext::class.java,
            MessagePreprocessor::class.java,
            DiscordParser.ParserOptions::class.java,
            java.lang.Boolean.TYPE,
        )
        patcher.patch(
            method,
            PreHook { call ->
                try {
                    val part = if (call.args[4] == DiscordParser.ParserOptions.REPLY) Part.REPLY else Part.MESSAGE
                    val nodes = markdown.parse(call.args[1] as? String ?: "", part = part)
                    (call.args[3] as MessagePreprocessor).process(nodes)
                    val context = call.args[2] as MessageRenderContext
                    // Before "(edited)", so Discord drops the last block's line break first, and no empty line is left
                    // under a quote or list.
                    val text = AstRenderer.render(nodes, context)
                    if (call.args[5] == true) {
                        // Under a code block, as on desktop, instead of inside its box.
                        if (endsInCodeBox(text)) text.append('\n')
                        EditedMessageNode<MessageRenderContext>(call.args[0] as Context).render(text, context)
                    }
                    ZeroSpaceWidthNode<MessageRenderContext>().render(text, context)
                    call.result = text
                } catch (e: Throwable) {
                    logger.error("Could not show a message's Markdown; Discord's own is used", e)
                }
            },
        )
    }

    private fun endsInCodeBox(text: SpannableStringBuilder): Boolean {
        val length = text.length
        for (box in text.getSpans(Math.max(0, length - 1), length, CodeBoxSpan::class.java)) {
            if (text.getSpanEnd(box) == length) return true
        }
        return false
    }

    /**
     * Embed titles and field values have parsers of their own. A link's preview shows several empty lines in a row as
     * one, since a site's description (like a YouTube video's) can have a dozen; a bot's embed keeps the ones it sent.
     */
    private fun patchEmbeds(markdown: ChatMarkdown) {
        val embeds = WidgetChatListAdapterItemEmbed::class.java
        // Discord parses an embed's texts inside onConfigure, on the main thread.
        var linkPreview = false
        patcher.patch(
            embeds.getDeclaredMethod("onConfigure", Integer.TYPE, ChatListEntry::class.java),
            PreHook { call ->
                val type = (call.args[1] as? EmbedEntry)?.embed?.k()
                linkPreview = type != null && type != EmbedType.RICH
            },
        )
        fun parser(name: String): Any? = embeds.getDeclaredField(name).apply { isAccessible = true }.get(null)
        val titles = parser("UI_THREAD_TITLES_PARSER")
        val values = parser("UI_THREAD_VALUES_PARSER")
        patcher.patch(
            Parser::class.java.getDeclaredMethod("parse", CharSequence::class.java, Any::class.java, List::class.java),
            PreHook { call ->
                val part = when (call.thisObject) {
                    titles -> Part.LINE
                    values -> Part.MESSAGE
                    else -> return@PreHook
                }
                try {
                    call.result =
                        markdown.parse(call.args[0] as CharSequence, call.args[1] as MessageParseState, part, linkPreview)
                } catch (e: Throwable) {
                    logger.error("Could not show an embed's Markdown; Discord's own is used", e)
                }
            },
        )
    }

    /** Masked links are drawn from their parsed text ([MaskedLinks]); Discord's draw it as plain text. */
    @Suppress("UNCHECKED_CAST")
    private fun patchMaskedLinks(markdown: ChatMarkdown) {
        // Both the typed method and the bridge Java calls through an Object.
        for (contextType in arrayOf(UrlNode.RenderContext::class.java, Any::class.java)) {
            patcher.patch(
                UrlNode::class.java.getDeclaredMethod("render", SpannableStringBuilder::class.java, contextType),
                PreHook { call ->
                    val context = call.args[1] as? MessageRenderContext ?: return@PreHook
                    val link = call.thisObject as UrlNode<MessageRenderContext>
                    val text = UrlNode.`access$getMask$p`(link) ?: return@PreHook
                    val content = link.children ?: markdown.parse(text, part = Part.LINK_TEXT)
                    MaskedLinks.render(link, text, content, call.args[0] as SpannableStringBuilder, context)
                    call.result = null
                },
            )
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun patchCodeColors() {
        patcher.patch(
            CodeNode::class.java.getDeclaredMethod("render", SpannableStringBuilder::class.java, Any::class.java),
            PreHook { call ->
                val context = call.args[1] as? BasicRenderContext ?: return@PreHook
                val code = call.thisObject as CodeNode<BasicRenderContext>
                if (CodeColors.render(code, call.args[0] as SpannableStringBuilder, context)) call.result = null
            },
        )
    }

    /** Chat messages use Discord's text view, other screens Fresco's; both are watched. */
    private fun patchTextViews(mentions: GameMentions) {
        for (type in arrayOf(FrescoTextView::class.java, ChatTextView::class.java)) {
            patcher.patch(
                type.getDeclaredMethod("setDraweeSpanStringBuilder", DraweeSpanStringBuilder::class.java),
                PreHook { call ->
                    val view = call.thisObject as TextView
                    val text = call.args[0] as? DraweeSpanStringBuilder
                    if (text == null) {
                        views.remove(view)
                    } else {
                        mentions.fill(text)
                        views[view] = true
                    }
                },
            )
        }
    }

    /**
     * Game mentions in custom statuses. The two methods that make a status' text cover every list and the profiles, also
     * for the fixes that draw statuses themselves; the text is then set through a view watched by [patchTextViews].
     */
    private fun patchStatuses(mentions: GameMentions) {
        val boolean = java.lang.Boolean.TYPE
        val makers = arrayOf(
            PresenceUtils::class.java.getDeclaredMethod(
                "getStatusDraweeSpanStringBuilder",
                Context::class.java,
                Presence::class.java,
                boolean,
                boolean,
                boolean,
                boolean,
            ),
            UserProfileHeaderView::class.java
                .getDeclaredMethod("getCustomStatusDraweeSpanStringBuilder", Activity::class.java, boolean),
        )
        for (maker in makers) {
            patcher.patch(
                maker,
                Hook { call ->
                    val text = call.result as? DraweeSpanStringBuilder ?: return@Hook
                    try {
                        mentions.showIn(text)
                    } catch (e: Throwable) {
                        logger.error("Could not show a status' game mentions", e)
                    }
                },
            )
        }
        patcher.patch(
            UserStatusPresenceCustomView::class.java
                .getDeclaredMethod("updateViewState", UserStatusPresenceCustomView.ViewState::class.java),
            Hook { call ->
                val line = (call.thisObject as View)
                    .findViewById<TextView>(ThemeUi.resourceId("user_status_presence_custom_text", "id")) ?: return@Hook
                val text = SpannableStringBuilder(line.text ?: "")
                if (mentions.showIn(text)) {
                    line.text = text
                    ownStatuses[line] = true
                } else {
                    ownStatuses.remove(line)
                }
            },
        )
    }

    /**
     * Sets each watched view's text again: that measures it anew (for new sizes and colors), keeps which spoilers are
     * open, and fills in game mentions that loaded.
     */
    internal fun refresh() {
        val mentions = games
        for (view in ArrayList(views.keys)) {
            val text = when (view) {
                is FrescoTextView -> view.j
                // Null once the view was given other text with setText.
                is ChatTextView -> chatTextBuilder.get(view) as? DraweeSpanStringBuilder
                else -> null
            } ?: continue
            mentions?.fill(text)
            when (view) {
                is FrescoTextView -> view.setDraweeSpanStringBuilder(text)
                is ChatTextView -> view.setDraweeSpanStringBuilder(text)
            }
        }
        for (line in ArrayList(ownStatuses.keys)) {
            val text = SpannableStringBuilder(line.text)
            if (mentions?.fill(text) == true) line.text = text
        }
    }
}
