package com.github.yutaplug.fixes.newserversettings.automod

import org.json.JSONArray
import org.json.JSONObject
import java.util.regex.Pattern

/** What a rule does when it finds something. */
internal object AutoModAction {
    const val BLOCK = 1
    const val ALERT = 2
    const val TIMEOUT = 3
    const val QUARANTINE = 4

    fun nameOf(action: Int): String? = when (action) {
        BLOCK -> "Block message"
        ALERT -> "Send alert"
        TIMEOUT -> "Time out member"
        QUARANTINE -> "Block member interactions"
        else -> null
    }

    /** The name of one of Fixes' own icons. */
    fun iconOf(action: Int): String = when (action) {
        BLOCK -> "new_icon_circlex"
        ALERT -> "new_icon_text"
        TIMEOUT -> "new_icon_clockwarning"
        else -> "ic_automod_member"
    }
}

/**
 * What a rule looks for: the kinds in Discord's web client, with its texts and limits. [most] is how many rules of a
 * kind a server can have. A new rule starts with [startsWith]. [icon] is one of Fixes' own.
 */
internal enum class AutoModKind(
    val trigger: Int,
    val title: String,
    val about: String,
    val icon: String,
    val most: Int,
    val actions: List<Int>,
    val startsWith: Int?,
) {
    PROFILES(
        6,
        "Block Words in Member Profile Names",
        "Block specific language in your members' usernames.",
        "ic_automod_face",
        1,
        listOf(AutoModAction.QUARANTINE, AutoModAction.ALERT),
        AutoModAction.QUARANTINE,
    ),
    MENTIONS(
        5,
        "Block Mention Spam",
        "Block messages with an excessive # of role and user mentions.",
        "new_icon_at",
        1,
        listOf(AutoModAction.BLOCK, AutoModAction.ALERT, AutoModAction.TIMEOUT),
        AutoModAction.BLOCK,
    ),
    SPAM(
        3,
        "Block Suspected Spam Content",
        "Monitor messages, Forum posts, and threads for potentially spammy content or activity. (Support for English only)",
        "ic_automod_face",
        1,
        listOf(AutoModAction.BLOCK, AutoModAction.ALERT),
        AutoModAction.BLOCK,
    ),
    WORD_LISTS(
        4,
        "Block Commonly Flagged Words",
        "Flag messages that contain profanity and more. (Support for English only)",
        "new_icon_menu",
        1,
        listOf(AutoModAction.BLOCK, AutoModAction.ALERT),
        AutoModAction.BLOCK,
    ),
    OWN_WORDS(
        1,
        "Block Custom Words",
        "Create your own filter to block specific language from your server.",
        "ic_automod_words",
        6,
        listOf(AutoModAction.BLOCK, AutoModAction.ALERT, AutoModAction.TIMEOUT),
        AutoModAction.BLOCK,
    ),

    /** Discord doesn't offer this one to everyone yet, so it's only shown where a server has it. */
    SERVER_RULES(
        7,
        "Enforce Server Rules (AI)",
        "Find messages that break your server's rules.",
        "ic_rules_channel",
        1,
        listOf(AutoModAction.ALERT),
        null,
    ),
    ;

    /** Whether it has words and patterns of your own. */
    val hasWords: Boolean get() = this == OWN_WORDS || this == PROFILES

    /** How many allowed words it takes, 0 when it has none. */
    val mostAllowed: Int get() = if (hasWords) 100 else if (this == WORD_LISTS) 1000 else 0

    /** What someone joins or changes on their profile isn't in a channel. */
    val hasChannels: Boolean get() = this != PROFILES

    companion object {
        fun of(trigger: Int): AutoModKind? {
            for (kind in values()) if (kind.trigger == trigger) return kind
            return null
        }
    }
}

/**
 * One AutoMod rule, as it's edited. [id] is 0 until Discord has it. What Discord sent is kept, so settings that aren't
 * known here go back as they were.
 */
internal class AutoModRule private constructor(val id: Long, val trigger: Int, private val sent: JSONObject) {
    val kind: AutoModKind? = AutoModKind.of(trigger)

    /** Whether the server has it. Discord also lists rules it suggests, which have to be made before they can be changed. */
    val exists: Boolean get() = id != 0L && id !in SUGGESTED
    var name = ""
    var enabled = true
    var words: List<String> = emptyList()
    var patterns: List<String> = emptyList()
    var allowed: List<String> = emptyList()
    val presets = LinkedHashSet<Int>()
    var mentionLimit = 20
    var stopsRaids = false

    /** What it does, by kind, each with its own settings. */
    val actions = LinkedHashMap<Int, JSONObject>()
    val exemptRoles = LinkedHashSet<Long>()
    val exemptChannels = LinkedHashSet<Long>()

    fun copy(): AutoModRule = if (id == 0L) of(toJson(), trigger) else read(toJson().put("id", id.toString()))

    var customMessage: String
        get() = actions[AutoModAction.BLOCK]?.let { textOf(it, "custom_message") } ?: ""
        set(text) {
            val block = actions[AutoModAction.BLOCK] ?: return
            if (text.isEmpty()) block.remove("custom_message") else block.put("custom_message", text)
        }

    /** The channel its alerts go to, or 0. */
    val alertChannel: Long get() = actions[AutoModAction.ALERT]?.let { textOf(it, "channel_id").toLongOrNull() } ?: 0L

    /** Also leaves that channel out of the rule, like the web client: the alerts there repeat what was found. */
    fun alertIn(channel: Long) {
        actions[AutoModAction.ALERT] = JSONObject().put("channel_id", channel.toString())
        if (kind?.hasChannels == true && exemptChannels.size < MOST_CHANNELS) exemptChannels.add(channel)
    }

    var timeoutSeconds: Int
        get() = actions[AutoModAction.TIMEOUT]?.optInt("duration_seconds") ?: 0
        set(seconds) {
            actions[AutoModAction.TIMEOUT] = JSONObject().put("duration_seconds", seconds)
        }

    /** What's sent to Discord to make or change it. */
    fun toJson(): JSONObject {
        val found = sent.optJSONObject("trigger_metadata")
        val settings = if (found == null) JSONObject() else JSONObject(found.toString())
        // The word lists' old name, which Discord sends along but the web client leaves out too.
        settings.remove("keyword_lists")
        if (kind?.hasWords == true) {
            settings.put("keyword_filter", JSONArray(words))
            settings.put("regex_patterns", JSONArray(patterns))
        }
        if (kind != null && kind.mostAllowed > 0) settings.put("allow_list", JSONArray(allowed))
        if (kind == AutoModKind.WORD_LISTS) settings.put("presets", JSONArray(presets.sorted()))
        if (kind == AutoModKind.MENTIONS) {
            settings.put("mention_total_limit", mentionLimit)
            settings.put("mention_raid_protection_enabled", stopsRaids)
        }
        val does = JSONArray()
        for ((type, about) in actions) does.put(JSONObject().put("type", type).put("metadata", JSONObject(about.toString())))
        val json = JSONObject()
            .put("name", name)
            .put("event_type", sent.optInt("event_type", if (kind == AutoModKind.PROFILES) 2 else 1))
            .put("trigger_type", trigger)
            .put("enabled", enabled)
            .put("actions", does)
            .put("exempt_roles", JSONArray(exemptRoles.map { it.toString() }))
            .put("exempt_channels", JSONArray(exemptChannels.map { it.toString() }))
        if (settings.length() > 0) json.put("trigger_metadata", settings)
        return json
    }

    /** What has to be changed before Discord takes it, or null. */
    fun problem(): String? {
        val kind = kind ?: return null
        if (name.trim().isEmpty()) return "Give the rule a name first"
        if (kind.hasWords) {
            if (words.isEmpty() && patterns.isEmpty()) return "Enter at least one word or regex pattern"
            if (words.size > MOST_WORDS) return "Enter $MOST_WORDS words at most"
            words.firstOrNull { it.length > WORD_LENGTH }?.let { return tooLong(it, WORD_LENGTH) }
            if (patterns.size > MOST_PATTERNS) return "Enter $MOST_PATTERNS regex patterns at most"
            patterns.firstOrNull { it.length > PATTERN_LENGTH }?.let { return tooLong(it, PATTERN_LENGTH) }
        }
        if (allowed.size > kind.mostAllowed) return "Allow ${kind.mostAllowed} words at most"
        allowed.firstOrNull { it.length > WORD_LENGTH }?.let { return tooLong(it, WORD_LENGTH) }
        if (kind == AutoModKind.WORD_LISTS && presets.isEmpty()) return "Pick at least one type of language"
        if (kind == AutoModKind.MENTIONS && (mentionLimit < 1 || mentionLimit > MOST_MENTIONS)) {
            return "The mention limit has to be from 1 to $MOST_MENTIONS"
        }
        if (actions.isEmpty()) return "Choose at least one response"
        return null
    }

    private fun tooLong(text: String, most: Int) = "\"${text.substring(0, 20)}…\" is longer than $most characters"

    companion object {
        const val NAME_LENGTH = 100
        const val MOST_WORDS = 1000
        const val WORD_LENGTH = 60
        const val MOST_PATTERNS = 10
        const val PATTERN_LENGTH = 260
        const val MOST_MENTIONS = 50
        const val MOST_ROLES = 20
        const val MOST_CHANNELS = 50
        const val MESSAGE_LENGTH = 300

        /** The ids of the rules Discord suggests, the same in every server (from the web client's code). */
        private val SUGGESTED = setOf(1030554520465440818L, 1582570202103681206L)

        private val BETWEEN_WORDS = Pattern.compile("[\\t\\r\\n,]")
        private val BETWEEN_LINES = Pattern.compile("[\\r\\n]")
        private val SPACES = Pattern.compile("\\s{2,}")
        private val SIGNS = Pattern.compile("[*\"']")

        fun count(number: Int, thing: String) = if (number == 1) "1 $thing" else "$number ${thing}s"

        /** A new rule of [kind], named after it, with a number when there are [others] of them already. */
        fun new(kind: AutoModKind, others: Int, community: Boolean): AutoModRule {
            val rule = AutoModRule(0L, kind.trigger, JSONObject())
            rule.name = if (others == 0) kind.title else "${kind.title} ${others + 1}"
            if (kind == AutoModKind.MENTIONS) rule.stopsRaids = community
            if (kind.startsWith != null) rule.actions[kind.startsWith] = JSONObject()
            return rule
        }

        /** One of the rules Discord sent. */
        fun read(json: JSONObject): AutoModRule {
            val rule = AutoModRule(json.optString("id").toLongOrNull() ?: 0L, json.optInt("trigger_type"), json)
            fill(rule, json)
            return rule
        }

        private fun of(json: JSONObject, trigger: Int) = AutoModRule(0L, trigger, json).also { fill(it, json) }

        private fun fill(rule: AutoModRule, json: JSONObject) {
            rule.name = textOf(json, "name")
            rule.enabled = json.optBoolean("enabled")
            val settings = json.optJSONObject("trigger_metadata")
            rule.words = texts(settings, "keyword_filter")
            rule.patterns = texts(settings, "regex_patterns")
            rule.allowed = texts(settings, "allow_list")
            for (preset in texts(settings, "presets")) preset.toIntOrNull()?.let { rule.presets.add(it) }
            if (settings != null && settings.has("mention_total_limit")) rule.mentionLimit = settings.optInt("mention_total_limit")
            rule.stopsRaids = settings?.optBoolean("mention_raid_protection_enabled") == true
            val does = json.optJSONArray("actions")
            var i = 0
            while (does != null && i < does.length()) {
                val action = does.optJSONObject(i++) ?: continue
                rule.actions[action.optInt("type")] = action.optJSONObject("metadata")?.let { JSONObject(it.toString()) } ?: JSONObject()
            }
            for (role in texts(json, "exempt_roles")) role.toLongOrNull()?.let { rule.exemptRoles.add(it) }
            for (channel in texts(json, "exempt_channels")) channel.toLongOrNull()?.let { rule.exemptChannels.add(it) }
        }

        /** The words in what was typed, one or more to a line, each once and sorted like the web client does. */
        fun wordsIn(typed: String): List<String> {
            val found = LinkedHashSet<String>()
            for (part in BETWEEN_WORDS.split(typed)) {
                val word = SPACES.matcher(part).replaceAll(" ").trim()
                if (word.isNotEmpty()) found.add(word)
            }
            return found.sortedWith(Comparator { a, b -> plain(a).compareTo(plain(b), true) })
        }

        private fun plain(word: String) = SIGNS.matcher(word).replaceAll("")

        /** The patterns in what was typed, one to a line, since a pattern can have commas. */
        fun patternsIn(typed: String): List<String> {
            val found = LinkedHashSet<String>()
            for (line in BETWEEN_LINES.split(typed)) line.trim().let { if (it.isNotEmpty()) found.add(it) }
            return ArrayList(found)
        }

        private fun texts(json: JSONObject?, name: String): List<String> {
            val all = json?.optJSONArray(name) ?: return emptyList()
            val found = ArrayList<String>()
            var i = 0
            while (i < all.length()) all.optString(i++).let { if (it.isNotEmpty()) found.add(it) }
            return found
        }

        private fun textOf(json: JSONObject, name: String) = if (json.isNull(name)) "" else json.optString(name)
    }
}
