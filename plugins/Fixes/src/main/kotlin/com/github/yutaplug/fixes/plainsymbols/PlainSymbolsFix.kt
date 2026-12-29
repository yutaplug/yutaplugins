package com.github.yutaplug.fixes.plainsymbols

import android.content.Context
import b.a.t.b.a.a as PlainText
import com.aliucord.patcher.PreHook
import com.discord.simpleast.core.parser.ParseSpec
import com.github.yutaplug.fixes.Fix
import java.util.regex.Matcher

/**
 * Newer Discord has no pictures for these three on purpose (its web app's emoji links leave them out), and shows them as
 * text wherever a message has them. A message is sent the same either way, so only drawing it changes.
 *
 * Discord makes emojis in text with two rules: one for the characters, and one for names, which also gets the
 * characters that come after other text. Both run once per emoji in a message.
 */
internal class PlainSymbolsFix :
    Fix(
        "PlainSymbols",
        "\u2122, \u00a9 and \u00ae as text",
        "\u2122, \u00a9 and \u00ae in messages stay small text instead of turning into emojis, like in newer Discord.",
    ) {
    override fun start(context: Context) {
        for (rule in arrayOf("createUnicodeEmojiRule", "createNamedEmojiRule")) {
            val type = Class.forName("com.discord.utilities.textprocessing.Rules\$$rule\$1")
            patcher.patch(
                type.declaredMethods.first { it.name == "parse" },
                PreHook { call ->
                    val symbol = PlainSymbols.of((call.args[0] as Matcher).group()) ?: return@PreHook
                    call.result = ParseSpec<Any, Any>(PlainText<Any>(symbol), call.args[2])
                },
            )
        }
    }

    override fun stop(context: Context) {}
}

internal object PlainSymbols {
    /** The character to show for [found], an emoji or its name between colons, or null when it's any other emoji. */
    fun of(found: String): String? = when (found) {
        // U+FE0F asks for the picture, also from Android's own font, so it's left out.
        "\u2122", "\u2122\ufe0f", ":tm:" -> "\u2122"
        "\u00a9", "\u00a9\ufe0f", ":copyright:" -> "\u00a9"
        "\u00ae", "\u00ae\ufe0f", ":registered:" -> "\u00ae"
        else -> null
    }
}
