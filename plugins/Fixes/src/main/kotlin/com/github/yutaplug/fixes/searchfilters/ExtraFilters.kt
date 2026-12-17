package com.github.yutaplug.fixes.searchfilters

import java.util.Calendar
import java.util.Locale
import java.util.regex.Pattern

/** A search filter 126.21 doesn't have, typed as `name: value`. [resource] is Discord's own translation of its name. */
internal enum class ExtraFilter(val key: String, val resource: String?, val example: String, val exampleResource: String?) {
    BEFORE("before", "search_filter_before", "specific date", "search_answer_date"),
    DURING("during", "search_filter_during", "specific date", "search_answer_date"),
    AFTER("after", "search_filter_after", "specific date", "search_answer_date"),
    PINNED("pinned", null, "true or false", null),
    AUTHOR_TYPE("authorType", null, "user, bot or webhook", null),
    FILE_TYPE("fileType", "search_filter_file_type", "extension", "search_answer_file_type"),
    FILE_NAME("fileName", "search_filter_file_name", "file name", "search_answer_file_name"),
    LINK_FROM("linkFrom", "search_filter_link_from", "website", "search_answer_link_from"),
    EXCLUDE("exclude", null, "link, file, bot and more", null),
    SORT("sort", null, "newest, oldest or relevant", null),
    ;

    val isDate: Boolean get() = this == BEFORE || this == DURING || this == AFTER
}

/** New answers of Discord's own `has:` filter, with what the API calls them. */
internal enum class ExtraHas(val word: String, val apiValue: String) {
    POLL("poll", "poll"),
    FORWARD("forward", "snapshot"),
}

/**
 * What `exclude:` can leave out: messages that have something, or that some kind of author sent. The API takes it as the
 * usual parameter with a `-` in front of the value. [resource] is Discord's own translation of [word].
 */
internal enum class Excluded(val word: String, val resource: String?, val parameter: String, val apiValue: String, val icon: String) {
    LINK("link", "search_answer_has_link", "has", "link", "ic_diag_link_24dp"),
    EMBED("embed", "search_answer_has_embed", "has", "embed", "ic_embed_white_24dp"),
    FILE("file", "search_answer_has_attachment", "has", "file", "ic_attachment_white_24dp"),
    VIDEO("video", "search_answer_has_video", "has", "video", "ic_play_circle_outline_white_24dp"),
    IMAGE("image", "search_answer_has_image", "has", "image", "ic_text_image_24dp"),
    SOUND("sound", "search_answer_has_sound", "has", "sound", "ic_sound_24dp"),
    STICKER("sticker", "search_answer_has_sticker", "has", "sticker", "ic_sticker_icon_24dp"),
    POLL("poll", null, "has", "poll", "ic_search_poll"),
    FORWARD("forward", null, "has", "snapshot", "ic_search_forward"),
    BOT("bot", null, "author_type", "bot", "ic_search_bot"),
    WEBHOOK("webhook", null, "author_type", "webhook", "ic_audit_webhook_white_24dp"),
    USER("user", null, "author_type", "user", "ic_profile_24dp"),
}

/**
 * Reads the new filters out of a search's text. They stay plain text in Discord's parsed query (which it saves in the
 * search history, where a class of the plugin's couldn't be read back), and are only taken out when the search is sent.
 *
 * [translate] gives Discord's word for a string resource, or null; the English names always work as well.
 */
internal class ExtraFilters(private val translate: (String) -> String?) {
    class Open(val filter: ExtraFilter, val start: Int, val value: String)

    private val names = HashMap<String, ExtraFilter>()
    private val shown = HashMap<ExtraFilter, String>()
    private val dateWords = HashMap<String, String>()
    private val excluded = HashMap<String, Excluded>()
    private val whole: Pattern
    private val open: Pattern

    init {
        for (filter in ExtraFilter.values()) {
            val word = filter.resource?.let(translate) ?: filter.key
            shown[filter] = word
            names[lower(filter.key)] = filter
            names[lower(word)] = filter
        }
        for (word in DATE_WORDS) {
            dateWords[lower(translate("search_shortcut_$word") ?: word)] = word
            dateWords[word] = word
        }
        for (kind in Excluded.values()) {
            excluded[lower(nameOf(kind))] = kind
            if (kind.word !in excluded) excluded[kind.word] = kind
        }
        val any = names.keys.sortedByDescending { it.length }.joinToString("|") { Pattern.quote(it) }
        val flags = Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
        whole = Pattern.compile("(?:^|\\s)($any):\\s*(\"[^\"]*\"|\\S+)", flags)
        open = Pattern.compile("(?:^|\\s)($any):\\s*(\"[^\"]*\"?|\\S*)$", flags)
    }

    /** The name shown and typed for [filter]. */
    fun nameOf(filter: ExtraFilter): String = shown[filter] ?: filter.key

    /** The word shown and typed for [kind]. */
    fun nameOf(kind: Excluded): String = kind.resource?.let(translate) ?: kind.word

    /** What `exclude: [answer]` leaves out, or null. */
    fun excludedBy(answer: String): Excluded? = excluded[lower(answer)]

    /** The answers offered for [filter]; a file name or website has none. */
    fun answersOf(filter: ExtraFilter): List<String> = when (filter) {
        ExtraFilter.BEFORE, ExtraFilter.DURING, ExtraFilter.AFTER -> DATE_WORDS.map { translate("search_shortcut_$it") ?: it }
        ExtraFilter.PINNED -> listOf("true", "false")
        ExtraFilter.AUTHOR_TYPE -> AUTHORS
        ExtraFilter.FILE_TYPE -> FILE_TYPES
        ExtraFilter.EXCLUDE -> Excluded.values().map { nameOf(it) }
        ExtraFilter.SORT -> listOf("newest", "oldest", "relevant")
        ExtraFilter.FILE_NAME, ExtraFilter.LINK_FROM -> emptyList()
    }

    /** The filter being typed at the end of [text], with what's typed of its value. */
    fun openIn(text: String): Open? {
        val found = open.matcher(text)
        if (!found.find()) return null
        val filter = names[lower(found.group(1)!!)] ?: return null
        return Open(filter, found.start(1), unquote(found.group(2)!!))
    }

    /**
     * Whether [text] ends with a filter that has no value yet. What follows is its value, also when Discord read it as an
     * answer of its own: it takes "link" and the like for one to has: wherever they are.
     */
    fun awaitsValue(text: String): Boolean = openIn(text)?.value?.isEmpty() == true

    /**
     * Adds the API parameters of [text]'s filters to [params] and returns the text without them. A filter whose value
     * makes no sense (`before: lunch`) stays in the text, so it's searched for as it was typed.
     */
    fun extract(text: String, params: ExtraParams): String {
        val found = whole.matcher(text)
        val rest = StringBuilder()
        var from = 0
        while (found.find()) {
            val filter = names[lower(found.group(1)!!)] ?: continue
            if (!addTo(params, filter, unquote(found.group(2)!!))) continue
            rest.append(text, from, found.start())
            from = found.end()
        }
        rest.append(text, from, text.length)
        return rest.toString().trim()
    }

    fun isValid(filter: ExtraFilter, value: String): Boolean = addTo(ExtraParams(), filter, value)

    private fun addTo(params: ExtraParams, filter: ExtraFilter, typed: String): Boolean {
        val value = typed.trim()
        if (value.isEmpty()) return false
        val word = lower(value)
        when (filter) {
            ExtraFilter.BEFORE -> params.endBefore(rangeOf(word)?.get(0) ?: return false)
            ExtraFilter.AFTER -> params.startAt(rangeOf(word)?.get(1) ?: return false)
            ExtraFilter.DURING -> {
                val range = rangeOf(word) ?: return false
                params.startAt(range[0])
                params.endBefore(range[1])
            }
            ExtraFilter.PINNED -> when (word) {
                "true", "yes" -> params.set("pinned", "true")
                "false", "no" -> params.set("pinned", "false")
                else -> return false
            }
            ExtraFilter.AUTHOR_TYPE -> if (word in AUTHORS) params.add("author_type", word) else return false
            ExtraFilter.FILE_TYPE -> {
                val extension = if (word[0] == '.') word.substring(1) else word
                if (extension.isEmpty()) return false
                params.add("attachment_extension", extension)
            }
            ExtraFilter.FILE_NAME -> params.add("attachment_filename", value)
            ExtraFilter.LINK_FROM -> {
                // Only the website's name counts: an address that was pasted whole works too.
                val host = word.substringAfter("://").substringBefore("/")
                if (host.isEmpty()) return false
                params.add("link_hostname", host)
            }
            ExtraFilter.EXCLUDE -> {
                val kind = excluded[word] ?: return false
                params.add(kind.parameter, "-" + kind.apiValue)
            }
            ExtraFilter.SORT -> params.order = when (word) {
                "newest", "new" -> SearchOrder.NEWEST
                "oldest", "old" -> SearchOrder.OLDEST
                "relevant", "relevance" -> SearchOrder.RELEVANT
                else -> return false
            }
        }
        return true
    }

    /** When [word] (a day, month or year as `2026-12-16`, `2026-12` or `2026`, or `today`, ...) starts and ends. */
    private fun rangeOf(word: String): LongArray? {
        val day = Calendar.getInstance()
        val length: Int
        val named = dateWords[word]
        if (named != null) {
            length = when (named) {
                "week" -> Calendar.WEEK_OF_YEAR
                "month" -> Calendar.MONTH
                "year" -> Calendar.YEAR
                else -> Calendar.DAY_OF_MONTH
            }
            when (named) {
                "yesterday" -> day.add(Calendar.DAY_OF_MONTH, -1)
                "week" -> day.set(Calendar.DAY_OF_WEEK, day.firstDayOfWeek)
                "month" -> day.set(Calendar.DAY_OF_MONTH, 1)
                "year" -> day.set(Calendar.DAY_OF_YEAR, 1)
            }
        } else {
            val date = DATE.matcher(word)
            if (!date.matches()) return null
            val month = date.group(2)
            val monthDay = date.group(3)
            length = if (monthDay != null) Calendar.DAY_OF_MONTH else if (month != null) Calendar.MONTH else Calendar.YEAR
            day.clear()
            // No February 31: that's a typing mistake, not March 3.
            day.isLenient = false
            day.set(
                Integer.parseInt(date.group(1)!!),
                if (month != null) Integer.parseInt(month) - 1 else 0,
                if (monthDay != null) Integer.parseInt(monthDay) else 1,
            )
        }
        day.set(Calendar.HOUR_OF_DAY, 0)
        day.set(Calendar.MINUTE, 0)
        day.set(Calendar.SECOND, 0)
        day.set(Calendar.MILLISECOND, 0)
        return try {
            val start = day.timeInMillis
            // Some places skip midnight when their clocks change, so the rest is worked out leniently.
            day.isLenient = true
            day.add(length, 1)
            longArrayOf(start, day.timeInMillis)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    companion object {
        private val USER_ID = Pattern.compile("(\\d{15,20})|<@!?(\\d{15,20})>")
        private val DATE = Pattern.compile("(\\d{4})(?:-(\\d{1,2})(?:-(\\d{1,2}))?)?")
        private val DATE_WORDS = listOf("today", "yesterday", "week", "month", "year")
        private val AUTHORS = listOf("user", "bot", "webhook")
        private val FILE_TYPES = listOf("png", "jpg", "gif", "mp4", "mp3", "pdf", "zip", "txt")

        private fun lower(text: String) = text.lowercase(Locale.ROOT)

        private fun unquote(value: String) = value.replace("\"", "")

        /** The user id [word] is, on its own or as a copied mention (`<@id>`), or null. */
        fun userId(word: String): String? {
            val found = USER_ID.matcher(word)
            return if (found.matches()) found.group(1) ?: found.group(2) else null
        }

        /** [value] as it's typed after a filter: in quotes when it has spaces. */
        fun quoted(value: String) = if (value.indexOf(' ') >= 0) "\"$value\"" else value
    }
}

internal enum class SearchOrder { NEWEST, OLDEST, RELEVANT }

/** The API parameters of a search's new filters. Several filters of one kind are all sent, dates are narrowed. */
internal class ExtraParams {
    val values = LinkedHashMap<String, ArrayList<String>>()
    var order: SearchOrder? = null
    private var minId = 0L
    private var maxId = Long.MAX_VALUE

    /** Always true, for callers that tell whether they took a word. */
    fun add(name: String, value: String): Boolean {
        val all = values.getOrPut(name) { ArrayList() }
        if (value !in all) all.add(value)
        return true
    }

    fun set(name: String, value: String) {
        values[name] = arrayListOf(value)
    }

    /** Messages from [time] on: `min_id` leaves out the id itself, so it's the one before the first of that time. */
    fun startAt(time: Long) {
        minId = Math.max(minId, idAt(time) - 1L)
        set(MIN_ID, minId.toString())
    }

    /** Messages before [time]. */
    fun endBefore(time: Long) {
        maxId = Math.min(maxId, idAt(time))
        set(MAX_ID, maxId.toString())
    }

    companion object {
        const val MIN_ID = "min_id"
        const val MAX_ID = "max_id"
        private const val DISCORD_EPOCH = 1420070400000L

        /** The lowest message id of [time]; 1 for anything before Discord existed. */
        private fun idAt(time: Long): Long = Math.max((time - DISCORD_EPOCH) shl 22, 1L)
    }
}
