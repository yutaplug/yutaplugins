package com.github.yutaplug.fixes.markdown

import b.a.t.b.b.e
import com.aliucord.api.SettingsAPI
import com.discord.simpleast.code.CodeNode
import com.discord.simpleast.core.node.Node
import com.discord.simpleast.core.parser.ParseSpec
import com.discord.simpleast.core.parser.Parser
import com.discord.simpleast.core.parser.Rule
import com.discord.utilities.textprocessing.MessageParseState
import com.discord.utilities.textprocessing.MessageRenderContext
import com.discord.utilities.textprocessing.Rules
import com.discord.utilities.textprocessing.node.UrlNode
import com.github.yutaplug.fixes.newemojis.EmojiText
import com.github.yutaplug.fixes.serverlinks.ServerLinkRule
import java.util.regex.Matcher
import java.util.regex.Pattern
import b.a.t.b.a.a as PlainText

internal typealias ChatNode = Node<MessageRenderContext>
internal typealias ChatRule = Rule<MessageRenderContext, ChatNode, MessageParseState>
internal typealias ChatSpec = ParseSpec<MessageRenderContext, MessageParseState>
internal typealias ChatParser = Parser<MessageRenderContext, in ChatNode, MessageParseState>
private typealias ChatBlockRule = Rule.BlockRule<MessageRenderContext, ChatNode, MessageParseState>

/** Which part of a message is being parsed, which decides the rules it gets. */
internal enum class Part {
    /** A whole message, forum post or embed field: every kind of block. */
    MESSAGE,

    /** A list item's text: headings, subtext and code blocks, but no lists or quotes. */
    LIST_ITEM,

    /** A heading's text or an embed title: no blocks. */
    LINE,

    /** A masked link's text: no blocks and no links. */
    LINK_TEXT,

    /** A reply preview: no blocks, and a heading's `#` or `-#` is dropped. */
    REPLY,
}

/**
 * Discord's message parser with current Markdown: Discord's own rules for everything 126.21 already knew, and this
 * fix's for headings, subtext, lists, quotes, code blocks, masked links, hex colors, game and command mentions, links
 * to a server's pages and the newer timestamps.
 *
 * Every call builds its own rules: simpleast reads a rule's matcher again after the rule parsed, so a rule that parses
 * its content (quotes, lists, headings, links) must not be reused by the parse inside it.
 */
internal class ChatMarkdown(private val settings: SettingsAPI, private val games: GameMentions) {
    fun parse(
        text: CharSequence,
        startState: MessageParseState = MessageParseState.`access$getInitialState$cp`(),
        part: Part = Part.MESSAGE,
        oneEmptyLine: Boolean = false,
    ): MutableList<ChatNode> {
        val blocks = part == Part.MESSAGE || part == Part.LIST_ITEM
        val discords = Rules.INSTANCE
        val parser = Parser<MessageRenderContext, ChatNode, MessageParseState>(false)
        parser.addRule(discords.createSoftHyphenRule())
        parser.addRule(EscapedRule())
        if (part == Part.REPLY) parser.addRule(ReplyMarkerRule())
        if (part == Part.MESSAGE && !startState.isInQuote) parser.addRule(QuoteRule())
        if (blocks) parser.addRule(HeadingRule())
        if (part == Part.MESSAGE) parser.addRule(ListRule())
        if (blocks) parser.addRule(fencedCode.get()!!)
        parser.addRule(discords.createInlineCodeRule())
        parser.addRule(discords.createSpoilerRule())
        parser.addRule(ColorCodeRule())
        if (part != Part.LINK_TEXT) {
            parser.addRule(MaskedLinkRule())
            parser.addRule(discords.createUrlNoEmbedRule())
            parser.addRule(discords.createUrlRule())
        }
        parser.addRule(discords.createCustomEmojiRule())
        parser.addRule(discords.createNamedEmojiRule())
        parser.addRule(discords.createUnescapeEmoticonRule())
        parser.addRule(discords.createChannelMentionRule())
        parser.addRule(discords.createRoleMentionRule())
        parser.addRule(discords.createUserMentionRule())
        parser.addRule(games.rule())
        parser.addRule(CommandMentionRule())
        parser.addRule(ServerLinkRule())
        parser.addRule(LiveEmojiRule(discords.createUnicodeEmojiRule()))
        parser.addRule(ShortTimestampRule())
        parser.addRule(discords.createTimestampRule())
        if (oneEmptyLine) parser.addRule(EmptyLinesRule())
        parser.addRule(LineBreakRule())
        // Bold, italics, underline, strikethrough and plain text.
        parser.addRules(e.a<MessageRenderContext, MessageParseState>(false, false))
        val plainText = discords.createTextReplacementRule<MessageRenderContext, MessageParseState>()
        plainText.matcher.usePattern(EmojiText.PATTERN)
        parser.addRule(plainText)

        var source = text.toString()
        if (source.indexOf('\r') >= 0) source = source.replace("\r\n", "\n")
        val nodes = parser.parse(source, startState)
        if (part == Part.MESSAGE) ListGroup.assign(nodes)
        return nodes
    }

    /** `> ` lines in a row, or `>>> ` and everything after it. The space after the arrow is required. */
    private inner class QuoteRule : ChatBlockRule(QUOTE) {
        override fun parse(match: Matcher, parser: ChatParser, state: MessageParseState): ChatSpec {
            val body = match.group(1) ?: QUOTE_MARKER.matcher(match.group(2) ?: "").replaceAll("")
            val quote = QuoteNode()
            for (child in parse(body, state.newBlockQuoteState(true))) quote.addChild(child)
            return ChatSpec(quote, state)
        }
    }

    /** `#`, `##` and `###` headings and `-#` subtext, each a line of its own. */
    private inner class HeadingRule : ChatBlockRule(HEADING) {
        override fun parse(match: Matcher, parser: ChatParser, state: MessageParseState): ChatSpec {
            val marker = match.group(1)!!
            val subtext = marker == "-#"
            val heading = TitleNode(settings, if (subtext) 0 else marker.length, match.group(3) == "\n")
            val text = match.group(2)!!
            for (child in parse(if (subtext) text else withoutClosingMarks(text), state, Part.LINE)) heading.addChild(child)
            return ChatSpec(heading, state)
        }
    }

    /** A `-`, `*` or `1.` line. Each two spaces (or tab) of indent nests it one level deeper. */
    private inner class ListRule : ChatBlockRule(LIST) {
        override fun parse(match: Matcher, parser: ChatParser, state: MessageParseState): ChatSpec {
            val indent = match.group(1)!!
            var width = 0
            var index = 0
            while (index < indent.length) width += if (indent[index++] == '\t') 4 else 1
            val marker = match.group(2)!!
            val number = if (marker.endsWith(".")) marker.substring(0, marker.length - 1).toIntOrNull() else null
            val item = ListLineNode(settings, Math.min(1 + width / 2, MAX_LIST_LEVEL), number, match.group(4) == "\n")
            for (child in parse(match.group(3)!!, state, Part.LIST_ITEM)) item.addChild(child)
            return ChatSpec(item, state)
        }
    }

    /** Discord's own masked link, with its text parsed too, so emoji, mentions and spoilers in it still show. */
    private inner class MaskedLinkRule : ChatRule(NEVER) {
        private val discordRule = Rules.INSTANCE.createMaskedLinkRule<MessageRenderContext, MessageParseState>()

        override fun match(source: CharSequence, lastCapture: String?, state: MessageParseState): Matcher? =
            discordRule.match(source, lastCapture, state)

        override fun parse(match: Matcher, parser: ChatParser, state: MessageParseState): ChatSpec {
            val made = discordRule.parse(match, parser, state)
            @Suppress("UNCHECKED_CAST")
            val link = made.a as ChatNode
            parse(match.group(1) ?: "", state, Part.LINK_TEXT).forEach { link.addChild(it) }
            return made
        }
    }

    private companion object {
        const val MAX_LIST_LEVEL = 8

        /** Matches nothing: for rules that match through another rule. */
        val NEVER: Pattern = Pattern.compile("(?!)")
        val QUOTE: Pattern = Pattern.compile("^(?: *>>> +([\\s\\S]*)| *>(?!>>) +([^\\n]*(?:\\n *>(?!>>) +[^\\n]*)*\\n?))")
        val QUOTE_MARKER: Pattern = Pattern.compile("(?m)^ *> ?")
        val HEADING: Pattern = Pattern.compile("^ *(#{1,3}|-#) +([^\\n]*?\\S)[ \\t]*(\\n|$)")
        val LIST: Pattern = Pattern.compile("^([ \\t]*)(\\d{1,9}\\.|[-*]) +(\\S(?:[^\\n]*\\S)?)[ \\t]*(\\n|$)")

        /** Discord's code block rule builds every syntax highlighter, so each thread makes it once. */
        val fencedCode = object : ThreadLocal<ChatRule>() {
            override fun initialValue(): ChatRule = FencedCodeRule()
        }
    }
}

/**
 * A line break on its own. Block rules only match at the start of a line, which simpleast tells from the text the last
 * rule took; Discord's text rule can take a line break together with what follows (`"\n1"`), which hid lists after text.
 */
private class LineBreakRule : ChatRule(LINE_BREAK) {
    override fun parse(match: Matcher, parser: ChatParser, state: MessageParseState): ChatSpec =
        ChatSpec(PlainText<MessageRenderContext>("\n"), state)
}

/** Several empty lines in a row, shown as one, as 126.21's own parser does. */
private class EmptyLinesRule : ChatRule(EMPTY_LINES) {
    override fun parse(match: Matcher, parser: ChatParser, state: MessageParseState): ChatSpec =
        ChatSpec(PlainText<MessageRenderContext>("\n\n"), state)
}

/** `\*` and the like: the character itself, never Markdown. */
private class EscapedRule : ChatRule(ESCAPED) {
    override fun parse(match: Matcher, parser: ChatParser, state: MessageParseState): ChatSpec =
        ChatSpec(PlainText<MessageRenderContext>(match.group(1)!!), state)
}

/** Reply previews show a heading's text without its `#` or `-#`, at normal size. */
private class ReplyMarkerRule : ChatRule(REPLY_MARKER) {
    override fun match(source: CharSequence, lastCapture: String?, state: MessageParseState): Matcher? =
        if (lastCapture == null) super.match(source, lastCapture, state) else null

    override fun parse(match: Matcher, parser: ChatParser, state: MessageParseState): ChatSpec =
        ChatSpec(PlainText<MessageRenderContext>(""), state)
}

/**
 * Fenced code with Discord's own rule (so highlighting still works), but always as a box, on one line
 * (```` ```code``` ````) too. Its pattern also takes the line break after the closing fence, which would otherwise
 * leave an empty line under the box.
 */
private class FencedCodeRule :
    ChatRule(Pattern.compile("^```(?:([\\w+\\-.]+?)?(\\s*\\n))?([^\\n].*?)\\n*```(?:[ \\t]*\\n)?", Pattern.DOTALL)) {
    private val discordRule = Rules.INSTANCE.createCodeBlockRule<MessageRenderContext, MessageParseState>()

    @Suppress("UNCHECKED_CAST")
    override fun parse(match: Matcher, parser: ChatParser, state: MessageParseState): ChatSpec {
        // Discord's rule reads groups 1 to 3, the same in this pattern.
        val discords = discordRule.parse(match, parser, state)
        for (child in discords.a.children ?: emptyList()) {
            if (child is CodeNode<*>) return ChatSpec(CodeBoxNode(child as CodeNode<MessageRenderContext>), state)
        }
        return discords
    }
}

/** `#RRGGBB` and `#RRGGBBAA`, as a whole word. */
private class ColorCodeRule : ChatRule(COLOR_CODE) {
    override fun match(source: CharSequence, lastCapture: String?, state: MessageParseState): Matcher? {
        val before = if (lastCapture.isNullOrEmpty()) ' ' else lastCapture[lastCapture.length - 1]
        return if (Character.isLetterOrDigit(before)) null else super.match(source, lastCapture, state)
    }

    override fun parse(match: Matcher, parser: ChatParser, state: MessageParseState): ChatSpec {
        val digits = match.group(1)!!
        val rgb = java.lang.Long.parseLong(digits.substring(0, 6), 16).toInt()
        // CSS order: the alpha comes last.
        val alpha = if (digits.length == 8) Integer.parseInt(digits.substring(6), 16) else 255
        return ChatSpec(ColorCodeNode(match.group(), (alpha shl 24) or (rgb and 0xFFFFFF)), state)
    }
}

/**
 * Discord's emoji rule, but with the pattern of the emoji list in use now: plugins that bring newer emoji replace it
 * after Discord's rule saved its own copy, and Discord's copy is made once, possibly while the emoji were still loading.
 */
private class LiveEmojiRule(private val discordRule: ChatRule) : ChatRule(NEVER_MATCHES) {
    override fun match(source: CharSequence, lastCapture: String?, state: MessageParseState): Matcher? {
        val inUse: Pattern? = Rules.`access$getEmojiDataProvider$p`(Rules.INSTANCE).unicodeEmojisPattern
        val byDiscord = discordRule.match(source, lastCapture, state)
        if (inUse == null) return byDiscord
        // A pattern that never matches stands in while the emoji load.
        if (inUse.pattern() == "\$a") return null
        val anchored = AnchoredEmoji.of(inUse, discordRule.matcher.pattern()) ?: return byDiscord
        val ours = anchored.matcher(source)
        val longer = ours.find() && (byDiscord == null || ours.end() > byDiscord.end())
        return if (longer) ours else byDiscord
    }

    override fun parse(match: Matcher, parser: ChatParser, state: MessageParseState): ChatSpec =
        discordRule.parse(match, parser, state)
}

/**
 * The emoji list's pattern anchored to the start, for [LiveEmojiRule], made once per pattern for every parse: it has
 * thousands of alternatives, and it was compiled again for each message (and each heading, list item and quote in
 * one) as it was shown. Null while Discord's own rule already matches with the same pattern, so the same long
 * match isn't run twice.
 */
private object AnchoredEmoji {
    private class Made(val source: Pattern, val anchored: Pattern?)

    @Volatile private var made: Made? = null

    fun of(inUse: Pattern, discords: Pattern): Pattern? {
        made?.let { if (it.source === inUse) return it.anchored }
        val same = discords.flags() == inUse.flags() && discords.pattern() == "^(" + inUse.pattern() + ")"
        val anchored = if (same) null else Pattern.compile("^(?:" + inUse.pattern() + ")", inUse.flags())
        made = Made(inUse, anchored)
        return anchored
    }
}

/**
 * A heading's text without the `#`s that may close it (`# Title #`), which Discord hides, also without a space before
 * them. A heading of only `#`s keeps one. Subtext has no closing marks.
 */
internal fun withoutClosingMarks(text: String): String {
    var end = text.length
    while (end > 1 && text[end - 1] == '#') end--
    if (end == text.length) return text
    while (end > 1 && (text[end - 1] == ' ' || text[end - 1] == '\t')) end--
    return text.substring(0, end)
}

/** The small rules' patterns, compiled once rather than for each parse. */
private val NEVER_MATCHES: Pattern = Pattern.compile("(?!)")
private val LINE_BREAK: Pattern = Pattern.compile("^\\n")
private val EMPTY_LINES: Pattern = Pattern.compile("^\\n(?:[ \\t]*\\n){2,}")
private val ESCAPED: Pattern = Pattern.compile("^\\\\([^0-9A-Za-z\\s])")
private val REPLY_MARKER: Pattern = Pattern.compile("^ *(?:#{1,3}|-#) +(?=\\S)")
private val COLOR_CODE: Pattern = Pattern.compile("^#([0-9a-fA-F]{8}|[0-9a-fA-F]{6})(?![0-9a-zA-Z])")

/**
 * Numbers list items the way Discord does: a list is numbered if its first item is (later `-` items keep counting),
 * starts at that item's number, and an item indented deeper starts a list inside the one above.
 */
internal class ListGroup(val parent: ListGroup?, val numbered: Boolean, private var next: Int) {
    /** 0 for a list at the top, 1 for a list inside it, and so on. */
    val nesting: Int = (parent?.nesting ?: -1) + 1
    val numbers = ArrayList<String>()

    /** Sizes in pixels, measured when its first item is drawn: see [ListLineNode]. */
    var measured = false
    var offset = 0
    var markerColumn = 0
    var margin = 0
    var dotRadius = 0f
    var ringWidth = 0f

    companion object {
        fun assign(nodes: List<ChatNode>) {
            val open = ArrayList<ListGroup>()
            val levels = ArrayList<Int>()
            for (node in nodes) {
                if (node !is ListLineNode) {
                    open.clear()
                    levels.clear()
                    continue
                }
                while (levels.isNotEmpty() && levels[levels.size - 1] > node.level) {
                    open.removeAt(open.size - 1)
                    levels.removeAt(levels.size - 1)
                }
                val group = if (levels.isNotEmpty() && levels[levels.size - 1] == node.level) {
                    open[open.size - 1]
                } else {
                    val created = ListGroup(open.lastOrNull(), node.number != null, node.number ?: 1)
                    open.add(created)
                    levels.add(node.level)
                    created
                }
                node.group = group
                if (group.numbered) {
                    val label = "${group.next++}."
                    node.marker = label
                    group.numbers.add(label)
                }
            }
        }
    }
}
