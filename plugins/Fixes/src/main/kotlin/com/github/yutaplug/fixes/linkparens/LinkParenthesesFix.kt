package com.github.yutaplug.fixes.linkparens

import android.content.Context
import com.aliucord.patcher.Hook
import com.discord.simpleast.core.node.Node
import com.discord.simpleast.core.parser.ParseSpec
import com.discord.simpleast.core.parser.Parser
import com.discord.simpleast.core.parser.Rule
import com.discord.utilities.textprocessing.Rules
import com.github.yutaplug.fixes.Fix
import java.util.regex.Matcher
import java.util.regex.Pattern

/**
 * Links that end in a parenthesis, like https://en.wikipedia.org/wiki/The_Hobbit_(film_series). 126.21's link
 * patterns never let a link end with ")", so a plain link lost its last ")" and opened a page that doesn't exist, and
 * one in <...> (no embed) didn't match at all and showed with its brackets as text.
 *
 * Like newer Discord, a link keeps a closing ")" that matches an opening one in it, and stops before one that
 * doesn't, so "(see https://example.com)" still leaves the ")" out. Discord makes its link rules each time it builds
 * a parser, so the rules it hands out are swapped for ones with these patterns; its own rules still make the links.
 */
internal class LinkParenthesesFix :
    Fix(
        "LinkParentheses",
        "Links with parentheses",
        "Links that end in a parenthesis, like Wikipedia's, open the right page, also in <> (no embed) and in masked " +
            "links ([text](link)).",
    ) {
    override fun start(context: Context) {
        val rules = Rules::class.java
        patcher.patch(
            rules.getDeclaredMethod("createUrlRule"),
            Hook { call ->
                @Suppress("UNCHECKED_CAST")
                val discords = call.result as? Rule<Any?, Node<Any?>, Any?> ?: return@Hook
                call.result = BalancedUrlRule(discords)
            },
        )
        val noEmbed = Class.forName("com.discord.utilities.textprocessing.Rules\$createUrlNoEmbedRule\$1")
            .getDeclaredConstructor(rules, Pattern::class.java)
        patcher.patch(
            rules.getDeclaredMethod("createUrlNoEmbedRule"),
            // Discord's own rule, only with a pattern that takes everything up to the closing ">".
            Hook { call -> call.result = noEmbed.newInstance(call.thisObject, NO_EMBED) },
        )
        patcher.patch(
            rules.getDeclaredMethod("createMaskedLinkRule"),
            Hook { call ->
                @Suppress("UNCHECKED_CAST")
                val discords = call.result as? Rule<Any?, Node<Any?>, Any?> ?: return@Hook
                call.result = BalancedMaskedLinkRule(discords)
            },
        )
    }

    override fun stop(context: Context) {}

    /**
     * A link up to the first space or "<", then trimmed like newer Discord: punctuation at its end isn't part of it,
     * and neither is a ")" more than it opened. [discords] makes the link from the trimmed match.
     */
    private class BalancedUrlRule<R, T : Node<R>, S>(private val discords: Rule<R, T, S>) : Rule<R, T, S>(CANDIDATE) {
        /** Gives the trimmed link as a match of its own: same pattern, held to the trimmed length. */
        private val trimmed: Matcher = CANDIDATE.matcher("")

        override fun match(source: CharSequence, lastCapture: String?, state: S): Matcher? {
            val found = matcher
            found.reset(source)
            if (!found.lookingAt()) return null
            val end = LinkEnds.end(source, 0, found.end())
            // At least one character after "https://" (or "http://"), like Discord's own pattern.
            val scheme = if (source[4] == 's') 8 else 7
            if (end <= scheme) return null
            trimmed.reset(source)
            trimmed.region(0, end)
            return if (trimmed.lookingAt()) trimmed else null
        }

        override fun parse(matcher: Matcher, parser: Parser<R, in T, S>, state: S): ParseSpec<R, S> =
            discords.parse(matcher, parser, state)
    }

    private companion object {
        /** Everything that could be a link; trimmed by [LinkEnds.end]. */
        val CANDIDATE: Pattern = Pattern.compile("^(https?://[^\\s<]+)")

        /** A link in <...>, which doesn't embed: anything up to the first ">". */
        val NO_EMBED: Pattern = Pattern.compile("^<(https?://[^\\s<>]+)>")
    }
}

/**
 * Masked links (`[text](address)`) whose address has parentheses. 126.21's pattern took the address up to the first
 * ")", so `[Test](<https://en.wikipedia.org/wiki/The_Hobbit_(film_series)>)` showed as "Test>)" and opened a page
 * that doesn't exist. Like newer Discord, an address in <> runs to the ">", and one without keeps parentheses that
 * close. Discord's own rule still checks the text first (it refuses ones that look like an attack on the parser) and
 * makes the link; anything these patterns don't take is left to Discord's.
 */
private class BalancedMaskedLinkRule<R, T : Node<R>, S>(private val discords: Rule<R, T, S>) :
    Rule<R, T, S>(MASKED_ANGLE) {
    private val angle: Matcher = MASKED_ANGLE.matcher("")
    private val bare: Matcher = MASKED_BARE.matcher("")

    override fun match(source: CharSequence, lastCapture: String?, state: S): Matcher? {
        val discordsMatch = discords.match(source, lastCapture, state) ?: return null
        angle.reset(source)
        if (angle.lookingAt()) return angle
        bare.reset(source)
        if (bare.lookingAt()) return bare
        return discordsMatch
    }

    override fun parse(matcher: Matcher, parser: Parser<R, in T, S>, state: S): ParseSpec<R, S> =
        discords.parse(matcher, parser, state)

    private companion object {
        /** A masked link's text, as Discord's own pattern takes it (group 1). */
        const val MASK_TEXT = "^\\[((?:\\[[^]]*]|[^]]|](?=[^\\[]*]))*)]"

        /** An optional title after the address, as in Discord's own pattern. */
        const val MASK_TITLE = "(?:\\s+['\"]([\\s\\S]*?)['\"])?\\s*\\)"

        /** `[text](<address>)`: the address (group 2) is everything up to the ">". */
        val MASKED_ANGLE: Pattern = Pattern.compile(MASK_TEXT + "\\(\\s*<([^\\s<>]+)>" + MASK_TITLE)

        /** `[text](address)`: the address (group 2) can hold parentheses that close, like a Wikipedia link. */
        val MASKED_BARE: Pattern =
            Pattern.compile(MASK_TEXT + "\\(\\s*(?!<)((?:\\([^\\s()]*\\)|[^\\s\\\\()]|\\\\.)*)" + MASK_TITLE)
    }
}
