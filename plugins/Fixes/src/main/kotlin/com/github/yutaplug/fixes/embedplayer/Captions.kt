package com.github.yutaplug.fixes.embedplayer

import java.util.regex.Pattern

/** A video's subtitles, read from WebVTT, or from YouTube's own XML (which its Android app's links always give). */
internal class Captions private constructor(private val lines: List<Line>) {
    private class Line(val from: Long, val to: Long, val text: String)

    val isEmpty: Boolean get() = lines.isEmpty()

    /** What to show at [position], or null. The lines are in order, so the last one that started is searched for. */
    fun at(position: Long): String? {
        var low = 0
        var high = lines.size - 1
        while (low <= high) {
            val middle = (low + high) ushr 1
            if (lines[middle].from <= position) low = middle + 1 else high = middle - 1
        }
        if (high < 0) return null
        return lines[high].takeIf { position < it.to }?.text
    }

    companion object {
        fun read(text: String): Captions {
            val lines = if (text.trimStart().startsWith("<?xml")) xml(text) else vtt(text)
            return Captions(lines.sortedBy { it.from })
        }

        private fun vtt(text: String): List<Line> {
            val found = ArrayList<Line>()
            for (block in text.replace("\r\n", "\n").split("\n\n")) {
                val rows = block.split('\n')
                var row = 0
                while (row < rows.size && !rows[row].contains("-->")) row++
                if (row == rows.size) continue
                val times = SPAN.matcher(rows[row])
                if (!times.find()) continue
                val shown = rows.drop(row + 1).map { clean(it) }.filter { it.isNotEmpty() }.joinToString("\n")
                add(found, timeOf(times.group(1)!!), timeOf(times.group(2)!!), shown)
            }
            return found
        }

        private fun xml(text: String): List<Line> {
            val found = ArrayList<Line>()
            val each = PARAGRAPH.matcher(text)
            while (each.find()) {
                val from = each.group(1)!!.toLong()
                add(found, from, from + each.group(2)!!.toLong(), clean(each.group(3)!!))
            }
            return found
        }

        private fun add(to: MutableList<Line>, from: Long, until: Long, text: String) {
            if (text.isNotEmpty() && until > from) to.add(Line(from, until, text))
        }

        private fun clean(text: String): String = TAG.matcher(text).replaceAll("")
            .replace("&#39;", "'").replace("&quot;", "\"").replace("&nbsp;", " ")
            .replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&").trim()

        /** `01:02:03.456`, or without the hours. */
        private fun timeOf(text: String): Long {
            var seconds = 0L
            for (part in text.substringBefore('.').split(':')) seconds = seconds * 60 + part.toLong()
            return seconds * 1000 + text.substringAfter('.').toLong()
        }

        private val SPAN = Pattern.compile("((?:\\d+:)?\\d+:\\d+\\.\\d{3})\\s+-->\\s+((?:\\d+:)?\\d+:\\d+\\.\\d{3})")
        private val PARAGRAPH = Pattern.compile("<p t=\"(\\d+)\" d=\"(\\d+)\"[^>]*>(.*?)</p>", Pattern.DOTALL)
        private val TAG = Pattern.compile("<[^>]*>")
    }
}
