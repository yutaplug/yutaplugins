package com.github.yutaplug.fixes.fakenitro

import java.util.Locale
import java.util.regex.Pattern

/**
 * Two profile colors written into a bio as invisible characters ("3y3"), as Vencord's FakeProfileThemes does:
 * `[#rrggbb,#rrggbb]`, with each character moved up to Unicode's tags block, which nothing draws.
 */
internal object HiddenColors {
    private const val TAGS = 0xE0000
    private val COLORS = Pattern.compile("\\[#([a-fA-F0-9]{1,6}),#([a-fA-F0-9]{1,6})]")

    /** The colors in [bio] (without opacity), or null when it has none. */
    fun read(bio: String?): IntArray? {
        // Every hidden character starts with this one, so most bios are done here.
        if (bio == null || bio.indexOf('\uDB40') < 0) return null
        val match = COLORS.matcher(hiddenText(bio, null))
        if (!match.find()) return null
        return intArrayOf(Integer.parseInt(match.group(1)!!, 16), Integer.parseInt(match.group(2)!!, 16))
    }

    /** [bio] with [colors] in place of those it had, or without any for null. */
    fun write(bio: String, colors: IntArray?): String {
        val clean = remove(bio)
        if (colors == null) return clean
        val text = String.format(Locale.ROOT, "[#%06x,#%06x]", colors[0] and 0xFFFFFF, colors[1] and 0xFFFFFF)
        val out = StringBuilder(clean)
        if (clean.isNotEmpty()) out.append(' ')
        var i = 0
        while (i < text.length) out.appendCodePoint(TAGS + text[i++].code)
        return out.toString()
    }

    /** Takes out only the colors: some flag emojis are made of the same kind of characters. */
    private fun remove(bio: String): String {
        val places = ArrayList<Int>()
        val match = COLORS.matcher(hiddenText(bio, places))
        if (!match.find()) return bio
        val out = StringBuilder(bio)
        var i = match.end() - 1
        while (i >= match.start()) {
            val at = places[i--]
            out.delete(at, at + 2)
        }
        // The space before them too.
        if (out.isNotEmpty() && out[out.length - 1] == ' ') out.setLength(out.length - 1)
        return out.toString()
    }

    /** The hidden characters of [bio] as normal ones, and where each is in it, added to [places]. */
    private fun hiddenText(bio: String, places: MutableList<Int>?): String {
        val out = StringBuilder()
        var i = 0
        while (i < bio.length) {
            val point = bio.codePointAt(i)
            if (point >= TAGS && point <= TAGS + 0x7F) {
                out.append((point - TAGS).toChar())
                places?.add(i)
            }
            i += Character.charCount(point)
        }
        return out.toString()
    }
}
