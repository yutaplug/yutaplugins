package com.github.yutaplug.fixes.anyemoji

import java.util.Locale
import java.util.regex.Pattern

/** An emoji of a server you're not in, as the message it was in named it. Discord's favorites only have its id. */
internal class OutsideEmoji(val id: Long, val name: String, val animated: Boolean) {
    /** What it's called while another emoji has the same name. */
    val longName get() = "$name-${id % 10000}"

    val tag get() = "<${if (animated) "a" else ""}:$name:$id>"
}

/** Saves these emojis as text, and finds their names in messages. Only text in and out, so it's unit tested. */
internal object OutsideEmojis {
    /** Code, real emojis and escaped colons stay as they are. 2 = a name between colons. */
    private val names = Pattern.compile("(`+).+?\\1(?!`)|<a?:\\w+:\\d+>|\\\\:|:([\\w-]{1,48}):", Pattern.DOTALL)

    fun write(emojis: Collection<OutsideEmoji>): String {
        val out = StringBuilder()
        for (emoji in emojis) {
            if (out.isNotEmpty()) out.append('\n')
            out.append(emoji.id).append(' ').append(if (emoji.animated) 'a' else 's').append(' ').append(emoji.name)
        }
        return out.toString()
    }

    fun read(text: String): List<OutsideEmoji> {
        val emojis = ArrayList<OutsideEmoji>()
        for (line in text.split("\n")) {
            val parts = line.split(" ")
            if (parts.size != 3 || parts[2].isEmpty()) continue
            emojis.add(OutsideEmoji(parts[0].toLongOrNull() ?: continue, parts[2], parts[1] == "a"))
        }
        return emojis
    }

    /** What each of [emojis] is called next to emojis named [taken] (in lower case). */
    fun shownNames(emojis: List<OutsideEmoji>, taken: Set<String>): List<String> {
        val used = HashSet<String>()
        return emojis.map { emoji ->
            val plain = emoji.name.lowercase(Locale.ROOT)
            if (plain !in taken && used.add(plain)) emoji.name else emoji.longName
        }
    }

    /**
     * [text] with the names of [emojis] turned into those emojis. Discord has already done that for the ones it knows,
     * so a name that's left isn't one of theirs.
     */
    fun resolve(text: String, emojis: List<OutsideEmoji>): String {
        if (emojis.isEmpty() || !text.contains(":")) return text
        val found = names.matcher(text)
        val out = StringBuilder()
        var copied = 0
        var from = 0
        while (from <= text.length && found.find(from)) {
            val name = found.group(2)
            if (name == null) {
                from = found.end()
                continue
            }
            val emoji = emojis.firstOrNull { it.longName == name } ?: emojis.firstOrNull { it.name == name }
            if (emoji == null) {
                // Its last colon can be the next name's first.
                from = found.end() - 1
                continue
            }
            out.append(text, copied, found.start()).append(emoji.tag)
            copied = found.end()
            from = copied
        }
        return if (copied == 0) text else out.append(text, copied, text.length).toString()
    }
}
