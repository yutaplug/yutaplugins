package com.github.yutaplug.fixes.onboarding

import com.aliucord.Http
import com.aliucord.Logger
import com.github.yutaplug.fixes.CaptchaRequests
import com.github.yutaplug.fixes.OpenActivities
import org.json.JSONArray
import org.json.JSONObject

/** One answer of a question. [emojiId] is 0 for a Unicode emoji, whose characters are then [emojiName]. */
internal class Answer(
    val id: Long,
    val title: String,
    val description: String,
    val emojiId: Long,
    val emojiName: String,
    val emojiAnimated: Boolean,
    val channelIds: List<Long>,
)

internal class Question(
    val id: Long,
    val title: String,
    val single: Boolean,
    val required: Boolean,
    /** Asked when joining, not only in Channels & Roles. */
    val whenJoining: Boolean,
    val answers: List<Answer>,
)

/** A server's onboarding, with the answers you gave. */
internal class ServerOnboarding(
    val questions: List<Question>,
    val defaultChannelIds: List<Long>,
    val chosen: Set<Long>,
    val questionsSeen: Map<String, Long>,
    val answersSeen: Map<String, Long>,
) {
    /** The channels that come with [answers]. */
    fun channelsOf(answers: Collection<Long>): Set<Long> {
        val found = HashSet<Long>()
        for (question in questions) {
            for (answer in question.answers) if (answer.id in answers) found.addAll(answer.channelIds)
        }
        return found
    }
}

/** Discord's onboarding endpoints (docs.discord.food: Guild, Onboarding Object). */
internal object OnboardingApi {
    private const val COMPLETED_ONBOARDING = 1 shl 1

    /** Blocking. */
    fun load(guildId: Long): ServerOnboarding {
        val json = get("/guilds/$guildId/onboarding")
        return ServerOnboarding(
            objects(json.optJSONArray("prompts")).map { question(it) },
            ids(json.optJSONArray("default_channel_ids")),
            HashSet(ids(json.optJSONArray("responses"))),
            times(json.optJSONObject("onboarding_prompts_seen")),
            times(json.optJSONObject("onboarding_responses_seen")),
        )
    }

    private fun question(json: JSONObject) = Question(
        id = id(json, "id"),
        title = text(json, "title"),
        single = json.optBoolean("single_select"),
        required = json.optBoolean("required"),
        whenJoining = json.optBoolean("in_onboarding"),
        answers = objects(json.optJSONArray("options")).map { option ->
            val emoji = option.optJSONObject("emoji") ?: JSONObject()
            Answer(
                id = id(option, "id"),
                title = text(option, "title"),
                description = text(option, "description"),
                emojiId = id(emoji, "id"),
                emojiName = text(emoji, "name"),
                emojiAnimated = emoji.optBoolean("animated"),
                channelIds = ids(option.optJSONArray("channel_ids")),
            )
        },
    )

    /** Whether you already went through [guildId]'s onboarding. Blocking. */
    fun isCompleted(guildId: Long): Boolean =
        get("/users/@me/guilds/$guildId/member").optInt("flags") and COMPLETED_ONBOARDING != 0

    /**
     * Saves your answers ([chosen], for all the questions), with [shown] counted as seen. [joining] is the first
     * time, which completes the onboarding. [done] runs on the main thread with an error, or null.
     */
    fun answer(
        logger: Logger,
        guildId: Long,
        onboarding: ServerOnboarding,
        shown: List<Question>,
        chosen: Set<Long>,
        joining: Boolean,
        done: (String?) -> Unit,
    ) {
        val now = System.currentTimeMillis()
        val questionsSeen = JSONObject()
        val answersSeen = JSONObject()
        for ((id, time) in onboarding.questionsSeen) questionsSeen.put(id, time)
        for ((id, time) in onboarding.answersSeen) answersSeen.put(id, time)
        for (question in shown) {
            questionsSeen.put(question.id.toString(), now)
            for (answer in question.answers) answersSeen.put(answer.id.toString(), now)
        }
        val responses = JSONArray()
        for (question in onboarding.questions) {
            for (answer in question.answers) if (answer.id in chosen) responses.put(answer.id.toString())
        }
        val body = JSONObject()
            .put("onboarding_responses", responses)
            .put("onboarding_prompts_seen", questionsSeen)
            .put("onboarding_responses_seen", answersSeen)
        val path = "/guilds/$guildId/onboarding-responses"
        CaptchaRequests.send({ OpenActivities.front() }, logger, path, if (joining) "POST" else "PUT", body) { _, error -> done(error) }
    }

    private fun get(path: String): JSONObject = Http.Request.newDiscordRNRequest(path, "GET").use { request ->
        request.setRequestTimeout(20_000).execute().use { response ->
            if (!response.ok()) throw IllegalStateException("Discord refused it (HTTP ${response.statusCode})")
            JSONObject(response.text())
        }
    }

    private fun objects(array: JSONArray?): List<JSONObject> {
        val found = ArrayList<JSONObject>()
        var i = 0
        while (array != null && i < array.length()) {
            array.optJSONObject(i)?.let { found.add(it) }
            i++
        }
        return found
    }

    private fun ids(array: JSONArray?): List<Long> {
        val found = ArrayList<Long>()
        var i = 0
        while (array != null && i < array.length()) {
            array.optString(i).toLongOrNull()?.let { found.add(it) }
            i++
        }
        return found
    }

    /** optString gives "null" for a null. */
    private fun text(json: JSONObject, name: String): String = if (json.isNull(name)) "" else json.optString(name)

    private fun id(json: JSONObject, name: String): Long = text(json, name).toLongOrNull() ?: 0L

    private fun times(json: JSONObject?): Map<String, Long> {
        val found = HashMap<String, Long>()
        for (id in json?.keys() ?: return found) found[id] = json.optLong(id)
        return found
    }
}
