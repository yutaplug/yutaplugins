package com.github.yutaplug.fixes.notificationtext

import org.json.JSONArray
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date
import java.util.regex.Matcher
import java.util.regex.Pattern

/**
 * The text for a push whose message has none of its own, from what else the push says about the message: its embeds,
 * Components v2, poll, stickers and attachments (docs.discord.food, "Message Create Structure"). [nameOf] looks up
 * who or what a mention is for (its kind, `@`, `&` or `#`, and its id), when the push doesn't say. There's always a
 * text, so a notification without one was made while Fixes wasn't running (Aliucord starts with Discord's screen).
 * [pollResult] gets the message's own embed for an ended poll, when the push's has no votes.
 */
internal class PushSummary(
    private val push: Map<String, String>,
    private val nameOf: (kind: String, id: Long) -> String?,
    private val pollResult: () -> JSONObject? = { null },
) {
    private val lines = ArrayList<String>()
    private var length = 0
    private val mentioned = HashMap<Long, String>()

    fun build(): String {
        val message = push["message"]?.let {
            try {
                JSONObject(it)
            } catch (_: Exception) {
                null
            }
        }
        // Discord wants what's in these hidden until the notification is opened.
        if (push["is_spoiler_channel"].toBoolean()) return kind(message)
        if (message != null) {
            each(message.optJSONArray("mentions")) { user ->
                val name = text(user.optJSONObject("member"), "nick") ?: text(user, "global_name") ?: text(user, "username")
                val id = user.optString("id").toLongOrNull()
                if (id != null && name != null) mentioned[id] = name
            }
            each(message.optJSONArray("embeds")) { addEmbed(it) }
            addComponents(message.optJSONArray("components"), 0)
        }
        if (lines.isEmpty()) {
            val question = clean(pollQuestion(message) ?: "")
            if (question.isNotEmpty()) addClean("Poll: $question")
        }
        if (lines.isEmpty()) {
            text(message?.optJSONArray("sticker_items")?.optJSONObject(0), "name")?.let { add("Sent a sticker: $it") }
        }
        if (lines.isEmpty()) media(message)?.let { lines.add(it) }
        if (lines.isEmpty()) return kind(message)
        val all = lines.joinToString("\n")
        return if (all.length <= MAX_LENGTH) all else all.substring(0, MAX_LENGTH).trim() + "…"
    }

    private fun pollQuestion(message: JSONObject?): String? =
        push["poll_question"]?.takeIf { it.trim().isNotEmpty() }
            ?: text(message?.optJSONObject("poll")?.optJSONObject("question"), "text")

    /** Only what kind of message it is, giving away nothing that's in it. */
    private fun kind(message: JSONObject?): String {
        val flags = push["message_flags"]?.toLongOrNull() ?: 0
        return when {
            push["message_reference_type"] == FORWARD -> "Forwarded a message"
            push["message_type_"] == POLL_RESULT -> "Poll ended"
            push["message_type_"] == AUTOMOD -> "AutoMod alert"
            pollQuestion(message) != null || message?.optJSONObject("poll") != null -> "Sent a poll"
            (message?.optJSONArray("sticker_items")?.length() ?: 0) > 0 -> "Sent a sticker"
            flags and VOICE_MESSAGE != 0L -> "Sent a voice message"
            // The variants Discord allows in a spoiler channel, where the others would tell how many there are.
            push["attachment_text_variant"] == "1" -> "Sent an image"
            push["attachment_text_variant"] == "3" -> "Sent a GIF"
            push["attachment_text_variant"] == "4" -> "Sent a video"
            else -> "New message"
        }
    }

    /** An ended poll's results: the fields' names are Discord's own keys ("Poll Result Embed Structure"). */
    private fun addPollResult(embed: JSONObject) {
        val values = HashMap<String, String>()
        readFields(embed, values)
        if (!values.containsKey("total_votes")) {
            try {
                pollResult()?.let { readFields(it, values) }
            } catch (_: Exception) {
                // The question alone, then.
            }
        }
        val question = clean(values["poll_question_text"] ?: "")
        addClean(if (question.isEmpty()) "Poll ended" else "Poll ended: $question")
        val total = values["total_votes"]?.toIntOrNull() ?: return
        val votes = if (total == 1) "1 vote" else "$total votes"
        val emoji = values["victor_answer_emoji_name"]?.let {
            if (values.containsKey("victor_answer_emoji_id")) ":$it:" else it
        }
        val winner = clean(values["victor_answer_text"] ?: emoji ?: "")
        addClean(
            when {
                total == 0 -> "No votes"
                winner.isEmpty() -> "No single winner ($votes)"
                else -> "Winner: $winner (${values["victor_answer_votes"] ?: "?"} of $votes)"
            },
        )
    }

    private fun readFields(embed: JSONObject, into: HashMap<String, String>) {
        each(embed.optJSONArray("fields")) { field ->
            val value = text(field, "value")
            if (value != null) into[field.optString("name")] = value
        }
    }

    private fun addEmbed(embed: JSONObject) {
        // The message's type says it too, should the push's embed come without one.
        if (embed.optString("type") == "poll_result" || push["message_type_"] == POLL_RESULT) return addPollResult(embed)
        if (embed.optString("type").startsWith("auto_moderation_") || push["message_type_"] == AUTOMOD) {
            val values = HashMap<String, String>()
            readFields(embed, values)
            return add(AutoModText.of(text(embed, "description")) { values[it] })
        }
        add(text(embed.optJSONObject("author"), "name"))
        add(text(embed, "title"))
        add(text(embed, "description"))
        each(embed.optJSONArray("fields")) { field ->
            val name = clean(text(field, "name") ?: "")
            val value = clean(text(field, "value") ?: "")
            addClean(if (name.isEmpty() || value.isEmpty()) name + value else "$name: $value")
        }
        if (lines.isEmpty()) add(text(embed.optJSONObject("footer"), "text"))
    }

    /** Components' texts (type 10) in order, wherever they are: containers, sections and collapsible items. */
    private fun addComponents(components: JSONArray?, depth: Int) {
        if (depth > MAX_DEPTH) return
        each(components) { part ->
            if (part.optInt("type") == TEXT_DISPLAY) add(text(part, "content"))
            addComponents(part.optJSONArray("components"), depth + 1)
            if (part.optInt("type") == COLLAPSIBLES) {
                each(part.optJSONArray("items")) { add(text(it, "label")) }
            }
        }
    }

    /** What was sent, when it's only media. */
    private fun media(message: JSONObject?): String? {
        when (push["attachment_text_variant"]?.toIntOrNull()) {
            1 -> return "Sent an image"
            2 -> return "Sent images"
            3 -> return "Sent a GIF"
            4 -> return "Sent a video"
            5 -> return "Sent videos"
        }
        val images = push["image_count"]?.toIntOrNull() ?: 0
        val videos = push["video_count"]?.toIntOrNull() ?: 0
        if (images > 0) return if (images == 1) "Sent an image" else "Sent $images images"
        if (videos > 0) return if (videos == 1) "Sent a video" else "Sent $videos videos"
        var found: String? = null
        each(message?.optJSONArray("embeds")) { embed ->
            if (found == null) {
                found = when {
                    embed.optString("type") == "gifv" -> "Sent a GIF"
                    embed.has("video") -> "Sent a video"
                    embed.has("image") || embed.has("thumbnail") -> "Sent an image"
                    else -> null
                }
            }
        }
        return found ?: if (hasMedia(message?.optJSONArray("components"), 0)) "Sent media" else null
    }

    private fun hasMedia(components: JSONArray?, depth: Int): Boolean {
        if (depth > MAX_DEPTH) return false
        var found = false
        each(components) { part ->
            val type = part.optInt("type")
            if (type == MEDIA_GALLERY || type == FILE || hasMedia(part.optJSONArray("components"), depth + 1)) found = true
        }
        return found
    }

    private fun add(raw: String?) {
        if (raw != null && length < MAX_LENGTH) addClean(clean(raw))
    }

    private fun addClean(line: String) {
        if (line.isEmpty() || length >= MAX_LENGTH) return
        lines.add(line)
        length += line.length + 1
    }

    /** [raw] without its Markdown, which notifications can't show. */
    private fun clean(raw: String): String {
        // More than this is never shown, and an embed's texts can be thousands of characters long.
        var text = if (raw.length > MAX_LENGTH * 2) raw.substring(0, MAX_LENGTH * 2) else raw
        text = replace(SPOILER, text) { "(spoiler)" }
        text = replace(LINK, text) { it.group(1)!! }
        text = replace(TAG, text) { tag(it) }
        text = LINE_MARKS.matcher(text).replaceAll("")
        text = STYLE_MARKS.matcher(text).replaceAll("")
        text = ESCAPES.matcher(text).replaceAll("$1")
        text = text.replace("\u200b", "")
        return EMPTY_LINES.matcher(text).replaceAll("\n").trim()
    }

    /** The text for a mention, custom emoji, timestamp or command. */
    private fun tag(match: Matcher): String {
        match.group(1)?.let { return ":$it:" }
        match.group(2)?.let { return "/$it" }
        val seconds = match.group(3)?.toLongOrNull()
        if (seconds != null) return time(seconds, match.group(4))
        val id = match.group(6)?.toLongOrNull()
        return when (match.group(5)) {
            "#" -> "#" + (id?.let { nameOf("#", it) } ?: "channel")
            "@&" -> "@" + (id?.let { nameOf("&", it) } ?: "role")
            null -> ""
            else -> "@" + (id?.let { mentioned[it] ?: nameOf("@", it) } ?: "someone")
        }
    }

    private fun time(seconds: Long, style: String?): String {
        val date = Date(seconds * 1000)
        val format = when (style) {
            "t" -> DateFormat.getTimeInstance(DateFormat.SHORT)
            "T" -> DateFormat.getTimeInstance(DateFormat.MEDIUM)
            "d" -> DateFormat.getDateInstance(DateFormat.SHORT)
            "D" -> DateFormat.getDateInstance(DateFormat.LONG)
            else -> DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
        }
        return format.format(date)
    }

    private companion object {
        /** About what an expanded notification has room for. */
        const val MAX_LENGTH = 600
        const val MAX_DEPTH = 5

        const val TEXT_DISPLAY = 10
        const val MEDIA_GALLERY = 12
        const val FILE = 13
        const val COLLAPSIBLES = 24

        /** `message_reference_type`, `message_type_` and a bit of `message_flags`. */
        const val FORWARD = "1"
        const val POLL_RESULT = "46"
        const val AUTOMOD = AutoModText.MESSAGE_TYPE.toString()
        const val VOICE_MESSAGE = 1L shl 13

        val SPOILER: Pattern = Pattern.compile("\\|\\|.+?\\|\\|", Pattern.DOTALL)
        val LINK: Pattern = Pattern.compile("\\[([^\\[\\]\\n]+)\\]\\(<?[a-zA-Z][a-zA-Z0-9+.-]*:[^\\s)]+(?:\\s+\"[^\"\\n]*\")?\\)")
        val TAG: Pattern = Pattern.compile(
            "<a?:(\\w+):\\d+>|</([^:>\\n]+):\\d+>|<t:(-?\\d{1,12})(?::([a-zA-Z]))?>|<(@[!&]?|#)(\\d{15,20})>",
        )
        val LINE_MARKS: Pattern = Pattern.compile("^[ \\t]*(?:#{1,3} |-# |>>> |> )|^```\\w*\\n", Pattern.MULTILINE)

        /** Bold, underline, strikethrough and code marks, and single * and _ only around words (not in snake_case). */
        val STYLE_MARKS: Pattern = Pattern.compile(
            "(?<!\\\\)(?:\\*\\*|~~|`+|(?<!\\w)_{1,3}(?=\\S)|(?<=\\S)_{1,3}(?!\\w)|(?<![\\w*])\\*(?=\\S)|(?<=\\S)\\*(?![\\w*]))",
        )
        val ESCAPES: Pattern = Pattern.compile("\\\\([^\\w\\s])")
        val EMPTY_LINES: Pattern = Pattern.compile("\\s*\\n\\s*")

        inline fun each(array: JSONArray?, use: (JSONObject) -> Unit) {
            if (array == null) return
            var i = 0
            while (i < array.length()) {
                array.optJSONObject(i++)?.let(use)
            }
        }

        /** A text field, or null when it's missing, null or empty. */
        fun text(json: JSONObject?, key: String): String? {
            if (json == null || json.isNull(key)) return null
            return json.optString(key).takeIf { it.trim().isNotEmpty() }
        }

        inline fun replace(pattern: Pattern, text: String, by: (Matcher) -> String): String {
            val matcher = pattern.matcher(text)
            if (!matcher.find()) return text
            val out = StringBuffer()
            do {
                matcher.appendReplacement(out, Matcher.quoteReplacement(by(matcher)))
            } while (matcher.find())
            return matcher.appendTail(out).toString()
        }
    }
}
